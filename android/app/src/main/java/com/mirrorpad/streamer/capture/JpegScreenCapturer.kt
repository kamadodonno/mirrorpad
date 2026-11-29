package com.mirrorpad.streamer.capture

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

class JpegScreenCapturer(
    val width: Int,
    val height: Int,
    private val quality: Int = 68,
    private val targetFps: Int = 24,
    private val onJpegFrame: (ByteArray) -> Unit
) {
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val running = AtomicBoolean(false)
    private var lastFrameAtMs = 0L
    private var reusableBitmap: Bitmap? = null

    @SuppressLint("WrongConstant")
    fun start(): Surface {
        running.set(true)
        val ht = HandlerThread("MirrorPadJpeg").apply { start() }
        val h = Handler(ht.looper)
        thread = ht
        handler = h

        val imgReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        val minIntervalMs = (1000L / targetFps).coerceAtLeast(16L)

        imgReader.setOnImageAvailableListener({ r ->
            if (!running.get()) return@setOnImageAvailableListener
            val image = try {
                r.acquireLatestImage()
            } catch (_: Exception) {
                null
            } ?: return@setOnImageAvailableListener

            try {
                val now = System.currentTimeMillis()
                if (now - lastFrameAtMs < minIntervalMs) {
                    return@setOnImageAvailableListener
                }
                lastFrameAtMs = now

                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * width
                val bmpWidth = width + rowPadding / pixelStride

                val bmp = reusableBitmap?.takeIf { it.width == bmpWidth && it.height == height }
                    ?: Bitmap.createBitmap(bmpWidth, height, Bitmap.Config.ARGB_8888).also {
                        reusableBitmap?.recycle()
                        reusableBitmap = it
                    }

                bmp.copyPixelsFromBuffer(buffer)
                val cropped = if (bmpWidth != width) {
                    Bitmap.createBitmap(bmp, 0, 0, width, height)
                } else {
                    bmp
                }

                val out = ByteArrayOutputStream(32 * 1024)
                cropped.compress(Bitmap.CompressFormat.JPEG, quality, out)
                if (cropped !== bmp) {
                    cropped.recycle()
                }
                onJpegFrame(out.toByteArray())
            } catch (_: Exception) {
            } finally {
                image.close()
            }
        }, h)

        reader = imgReader
        return imgReader.surface
    }

    fun stop() {
        running.set(false)
        try {
            reader?.setOnImageAvailableListener(null, null)
            reader?.close()
        } catch (_: Exception) {
        }
        reader = null
        reusableBitmap?.recycle()
        reusableBitmap = null
        thread?.quitSafely()
        thread = null
        handler = null
    }
}
