package com.mirrorpad.streamer.capture

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

class H264ScreenEncoder(
    val width: Int,
    val height: Int,
    val rotation: Int,
    private val bitrateBps: Int = 5_000_000,
    private val fps: Int = 60,
    private val onConfig: (sps: ByteArray, pps: ByteArray) -> Unit,
    private val onEncodedFrame: (data: ByteArray, isKeyFrame: Boolean, timestampUs: Long) -> Unit,
    private val onError: (String) -> Unit
) {
    private var codec: MediaCodec? = null
    var inputSurface: Surface? = null
        private set

    private val running = AtomicBoolean(false)
    private var drainThread: Thread? = null

    @Volatile
    var latestSps: ByteArray? = null
        private set

    @Volatile
    var latestPps: ByteArray? = null
        private set

    fun start(): Surface? {
        if (!running.compareAndSet(false, true)) return inputSurface
        return try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                )
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
                setInteger(
                    MediaFormat.KEY_BITRATE_MODE,
                    MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
                )
            }

            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = encoder.createInputSurface()
            encoder.start()

            codec = encoder
            inputSurface = surface

            drainThread = Thread(::drainLoop, "MirrorPadH264").apply {
                priority = Thread.MAX_PRIORITY
                isDaemon = true
                start()
            }
            surface
        } catch (t: Throwable) {
            running.set(false)
            onError(t.message ?: "Failed to initialize H.264 encoder")
            null
        }
    }

    fun requestKeyFrame() {
        try {
            val params = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            }
            codec?.setParameters(params)
        } catch (_: Exception) {
        }
    }

    fun stop() {
        running.set(false)
        drainThread?.interrupt()
        drainThread = null
        try {
            codec?.signalEndOfInputStream()
        } catch (_: Exception) {
        }
        try {
            codec?.stop()
        } catch (_: Exception) {
        }
        try {
            codec?.release()
        } catch (_: Exception) {
        }
        codec = null
        try {
            inputSurface?.release()
        } catch (_: Exception) {
        }
        inputSurface = null
    }

    private fun drainLoop() {
        val info = MediaCodec.BufferInfo()
        while (running.get() && !Thread.currentThread().isInterrupted) {
            val encoder = codec ?: break
            val index = try {
                encoder.dequeueOutputBuffer(info, 15_000L)
            } catch (_: Exception) {
                break
            }

            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    extractCsdFromFormat(encoder.outputFormat)
                }

                index >= 0 -> {
                    try {
                        val outBuf = encoder.getOutputBuffer(index)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val bytes = ByteArray(info.size)
                            outBuf.get(bytes)

                            if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                parseAndStoreSpsPps(bytes)
                            } else {
                                val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                                onEncodedFrame(bytes, isKey, info.presentationTimeUs)
                            }
                        }
                    } finally {
                        try {
                            encoder.releaseOutputBuffer(index, false)
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }
    }

    private fun extractCsdFromFormat(format: MediaFormat) {
        val spsBuf = format.getByteBuffer("csd-0")
        val ppsBuf = format.getByteBuffer("csd-1")
        if (spsBuf != null && ppsBuf != null) {
            val sps = stripStartCode(toByteArray(spsBuf))
            val pps = stripStartCode(toByteArray(ppsBuf))
            if (sps.isNotEmpty() && pps.isNotEmpty()) {
                latestSps = sps
                latestPps = pps
                onConfig(sps, pps)
            }
        }
    }

    private fun parseAndStoreSpsPps(annexB: ByteArray) {
        val nalus = splitAnnexBNalus(annexB)
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        for (nal in nalus) {
            if (nal.isEmpty()) continue
            val nalType = nal[0].toInt() and 0x1F
            if (nalType == 7) sps = nal
            if (nalType == 8) pps = nal
        }
        if (sps != null && pps != null) {
            latestSps = sps
            latestPps = pps
            onConfig(sps, pps)
        }
    }

    private fun toByteArray(buf: ByteBuffer): ByteArray {
        val dup = buf.duplicate()
        val arr = ByteArray(dup.remaining())
        dup.get(arr)
        return arr
    }

    private fun stripStartCode(bytes: ByteArray): ByteArray {
        if (bytes.size >= 4 && bytes[0] == 0.toByte() && bytes[1] == 0.toByte() &&
            bytes[2] == 0.toByte() && bytes[3] == 1.toByte()
        ) {
            return bytes.copyOfRange(4, bytes.size)
        }
        if (bytes.size >= 3 && bytes[0] == 0.toByte() && bytes[1] == 0.toByte() &&
            bytes[2] == 1.toByte()
        ) {
            return bytes.copyOfRange(3, bytes.size)
        }
        return bytes
    }

    private fun splitAnnexBNalus(data: ByteArray): List<ByteArray> {
        val result = ArrayList<ByteArray>()
        var i = 0
        var naluStart = -1
        while (i < data.size - 2) {
            val is4 = i + 3 < data.size &&
                data[i] == 0.toByte() && data[i + 1] == 0.toByte() &&
                data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()
            val is3 = data[i] == 0.toByte() && data[i + 1] == 0.toByte() &&
                data[i + 2] == 1.toByte()
            if (is4 || is3) {
                if (naluStart >= 0 && i > naluStart) {
                    result.add(data.copyOfRange(naluStart, i))
                }
                i += if (is4) 4 else 3
                naluStart = i
            } else {
                i++
            }
        }
        if (naluStart >= 0 && naluStart < data.size) {
            result.add(data.copyOfRange(naluStart, data.size))
        }
        return result
    }
}
