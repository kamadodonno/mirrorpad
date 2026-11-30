package com.mirrorpad.streamer.capture

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.util.Log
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
    companion object {
        private const val TAG = "MirrorPadH264"
    }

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
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            configureWithProfileFallback(encoder)
            val surface = encoder.createInputSurface()
            encoder.start()

            codec = encoder
            inputSurface = surface
            Log.d(TAG, "Started encoder ${encoder.name} ${width}x${height}")

            drainThread = Thread(::drainLoop, "MirrorPadH264").apply {
                priority = Thread.MAX_PRIORITY
                isDaemon = true
                start()
            }
            surface
        } catch (t: Throwable) {
            Log.e(TAG, "Encoder start failed", t)
            running.set(false)
            onError(t.message ?: "Failed to initialize H.264 encoder")
            null
        }
    }

    private fun configureWithProfileFallback(encoder: MediaCodec) {
        val repeatUs = (1_000_000L / fps.coerceAtLeast(15)).coerceIn(8_333L, 33_333L)
        val baseFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, repeatUs)
            setInteger(
                MediaFormat.KEY_BITRATE_MODE,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
            )
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel41)
        }
        try {
            encoder.configure(baseFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (e: Exception) {
            Log.w(TAG, "Profile/FPS configure failed ($fps fps), stepping down cleanly", e)
            val safeFps = fps.coerceAtMost(60)
            val fallback = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                )
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                setInteger(MediaFormat.KEY_FRAME_RATE, safeFps)
                setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 16_666L)
            }
            try {
                encoder.configure(fallback, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            } catch (_: Exception) {
                val minimal = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(
                        MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                    )
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                    setInteger(MediaFormat.KEY_FRAME_RATE, safeFps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                encoder.configure(minimal, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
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
                    Log.d(TAG, "INFO_OUTPUT_FORMAT_CHANGED: ${encoder.outputFormat}")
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
                                Log.d(TAG, "CODEC_CONFIG bytes=${bytes.size}")
                                parseAndStoreSpsPps(bytes)
                            } else {
                                val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                                if (latestSps == null || latestPps == null) {
                                    parseAndStoreSpsPps(bytes)
                                }
                                val outBytes = if (isKey) prependSpsPpsIfMissing(bytes) else bytes
                                onEncodedFrame(outBytes, isKey, info.presentationTimeUs)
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

    private fun prependSpsPpsIfMissing(frameBytes: ByteArray): ByteArray {
        val sps = latestSps ?: return frameBytes
        val pps = latestPps ?: return frameBytes
        val nalus = splitAnnexBNalus(frameBytes)
        val hasSps = nalus.any { it.isNotEmpty() && (it[0].toInt() and 0x1F) == 7 }
        if (hasSps) return frameBytes

        val startCode = byteArrayOf(0, 0, 0, 1)
        val combined = ByteArray(4 + sps.size + 4 + pps.size + frameBytes.size)
        var pos = 0
        System.arraycopy(startCode, 0, combined, pos, 4); pos += 4
        System.arraycopy(sps, 0, combined, pos, sps.size); pos += sps.size
        System.arraycopy(startCode, 0, combined, pos, 4); pos += 4
        System.arraycopy(pps, 0, combined, pos, pps.size); pos += pps.size
        System.arraycopy(frameBytes, 0, combined, pos, frameBytes.size)
        return combined
    }

    private fun extractCsdFromFormat(format: MediaFormat) {
        var sps: ByteArray? = null
        var pps: ByteArray? = null

        for (key in listOf("csd-0", "csd-1")) {
            val buf = format.getByteBuffer(key) ?: continue
            val raw = toByteArray(buf)
            val nalus = splitAnnexBNalus(raw)
            if (nalus.isEmpty() && raw.isNotEmpty()) {
                val stripped = stripStartCode(raw)
                if (stripped.isNotEmpty()) {
                    when (stripped[0].toInt() and 0x1F) {
                        7 -> sps = stripped
                        8 -> pps = stripped
                    }
                }
            } else {
                for (nal in nalus) {
                    if (nal.isEmpty()) continue
                    when (nal[0].toInt() and 0x1F) {
                        7 -> sps = nal
                        8 -> pps = nal
                    }
                }
            }
        }

        if (sps != null && pps != null) {
            Log.d(TAG, "Extracted SPS(${sps.size}) + PPS(${pps.size}) from format")
            latestSps = sps
            latestPps = pps
            onConfig(sps, pps)
        }
    }

    private fun parseAndStoreSpsPps(annexB: ByteArray) {
        val nalus = splitAnnexBNalus(annexB)
        var sps: ByteArray? = latestSps
        var pps: ByteArray? = latestPps
        var updated = false
        for (nal in nalus) {
            if (nal.isEmpty()) continue
            val nalType = nal[0].toInt() and 0x1F
            if (nalType == 7) {
                sps = nal
                updated = true
            }
            if (nalType == 8) {
                pps = nal
                updated = true
            }
        }
        if (updated && sps != null && pps != null) {
            Log.d(TAG, "Parsed SPS(${sps.size}) + PPS(${pps.size}) from Annex-B")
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
