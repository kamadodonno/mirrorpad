package com.mirrorpad.streamer.capture

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import java.util.concurrent.atomic.AtomicBoolean

class AudioStreamer(
    private val mediaProjection: MediaProjection,
    private val includeNotifications: Boolean = true,
    private val onConfig: (sampleRate: Int, channels: Int, bitsPerSample: Int) -> Unit,
    private val onAudioData: (data: ByteArray, length: Int, timestampUs: Long) -> Unit,
    private val onError: (String) -> Unit
) {
    companion object {
        const val SAMPLE_RATE = 48000
        const val CHANNELS = 2
        const val BITS_PER_SAMPLE = 16
        private const val CHUNK_BYTES = 3840 // 20ms @ 48kHz stereo 16-bit
    }

    private val running = AtomicBoolean(false)
    private var thread: Thread? = null
    private var audioRecord: AudioRecord? = null

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            onError("Internal audio capture requires Android 10 or newer.")
            return false
        }
        if (!running.compareAndSet(false, true)) return true

        return try {
            val builder = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)

            if (includeNotifications) {
                builder
                    .addMatchingUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .addMatchingUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .addMatchingUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .addMatchingUsage(AudioAttributes.USAGE_ALARM)
                    .addMatchingUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            }

            val captureConfig = builder.build()

            val audioFormat = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(CHUNK_BYTES * 4)

            val record = AudioRecord.Builder()
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(minBuf)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                running.set(false)
                onError("Could not initialize AudioRecord for playback capture.")
                return false
            }

            audioRecord = record
            onConfig(SAMPLE_RATE, CHANNELS, BITS_PER_SAMPLE)
            record.startRecording()

            thread = Thread(::captureLoop, "MirrorPadAudio").apply {
                priority = Thread.MAX_PRIORITY
                isDaemon = true
                start()
            }
            true
        } catch (t: Throwable) {
            running.set(false)
            onError(t.message ?: "Failed to start audio capture.")
            false
        }
    }

    fun stop() {
        running.set(false)
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        thread?.interrupt()
        thread = null
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null
    }

    fun isRunning(): Boolean = running.get()

    private fun captureLoop() {
        val buf = ByteArray(CHUNK_BYTES)
        while (running.get() && !Thread.currentThread().isInterrupted) {
            val record = audioRecord ?: break
            val read = record.read(buf, 0, buf.size)
            if (read > 0) {
                val ts = System.nanoTime() / 1000L
                onAudioData(buf, read, ts)
            } else if (read < 0) {
                break
            }
        }
    }
}
