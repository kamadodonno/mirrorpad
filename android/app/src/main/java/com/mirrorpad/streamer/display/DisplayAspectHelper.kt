package com.mirrorpad.streamer.display

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import androidx.core.content.ContextCompat

object DisplayAspectHelper {

    private const val PREFS_NAME = "mirrorpad_display_prefs"
    private const val KEY_WAS_RESIZED = "was_resized"

    fun canWriteSystemSettings(context: Context): Boolean {
        return Settings.System.canWrite(context)
    }

    fun togglePhoneRotation(context: Context): Boolean {
        if (!Settings.System.canWrite(context)) return false
        return try {
            Settings.System.putInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0)
            val current = Settings.System.getInt(context.contentResolver, Settings.System.USER_ROTATION, Surface.ROTATION_0)
            val next = if (current == Surface.ROTATION_0 || current == Surface.ROTATION_180) {
                Surface.ROTATION_90
            } else {
                Surface.ROTATION_0
            }
            Settings.System.putInt(context.contentResolver, Settings.System.USER_ROTATION, next)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun hasWriteSecureSettings(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("PrivateApi")
    fun set43DisplaySize(context: Context, enable: Boolean): Boolean {
        if (!hasWriteSecureSettings(context)) return false
        return try {
            val wmgClass = Class.forName("android.view.WindowManagerGlobal")
            val getWmMethod = wmgClass.getMethod("getWindowManagerService")
            val wmService = getWmMethod.invoke(null) ?: return false

            if (enable) {
                val (nativeW, nativeH) = getPhysicalBounds(context)
                val shortSide = minOf(nativeW, nativeH)
                val targetLong = ((shortSide * 4) / 3).let { ((it + 8) / 16) * 16 }
                val targetW = if (nativeW < nativeH) shortSide else targetLong
                val targetH = if (nativeW < nativeH) targetLong else shortSide

                val setMethod = wmService.javaClass.getMethod(
                    "setForcedDisplaySize",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType
                )
                setMethod.invoke(wmService, Display.DEFAULT_DISPLAY, targetW, targetH)
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_WAS_RESIZED, true).apply()
                true
            } else {
                val clearMethod = wmService.javaClass.getMethod(
                    "clearForcedDisplaySize",
                    Int::class.javaPrimitiveType
                )
                clearMethod.invoke(wmService, Display.DEFAULT_DISPLAY)
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_WAS_RESIZED, false).apply()
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun restoreIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_WAS_RESIZED, false)) {
            set43DisplaySize(context, false)
        }
    }

    private fun getPhysicalBounds(context: Context): Pair<Int, Int> {
        val dmService = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val defaultDisplay = dmService.getDisplay(Display.DEFAULT_DISPLAY)
        val dispCtx = if (defaultDisplay != null) context.createDisplayContext(defaultDisplay) else context
        val wm = dispCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            defaultDisplay?.getRealMetrics(dm)
            (if (dm.widthPixels > 0) dm.widthPixels else 1080) to (if (dm.heightPixels > 0) dm.heightPixels else 2400)
        }
    }
}
