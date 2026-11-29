package com.mirrorpad.streamer.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class MirrorNotificationListenerService : NotificationListenerService() {

    companion object {
        @Volatile
        var instance: MirrorNotificationListenerService? = null
            private set

        @Volatile
        var isStreamingActive: Boolean = false

        @Volatile
        var relayNotificationSound: Boolean = true

        @Volatile
        var relayNotificationBanner: Boolean = true

        @Volatile
        var onBannerEvent: ((appName: String, title: String, text: String) -> Unit)? = null

        fun isNotificationAccessEnabled(context: Context): Boolean {
            if (instance != null) return true
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val cn = ComponentName(context, MirrorNotificationListenerService::class.java).flattenToString()
            return flat.split(":").any { it.equals(cn, ignoreCase = true) }
        }
    }

    private var lastKey: String = ""
    private var lastPostAtMs: Long = 0L

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance === this) {
            instance = null
        }
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || !isStreamingActive) return
        if (sbn.packageName == packageName) return
        if (sbn.isOngoing) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return

        val now = System.currentTimeMillis()
        val dedupKey = "${sbn.packageName}|$title|$text"
        if (dedupKey == lastKey && (now - lastPostAtMs) < 900L) return
        lastKey = dedupKey
        lastPostAtMs = now

        val appName = try {
            val ai = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            sbn.packageName
        }

        if (relayNotificationSound) {
            playRelayChime()
        }
        if (relayNotificationBanner) {
            onBannerEvent?.invoke(appName, title, text)
        }
    }

    private fun playRelayChime() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
            val mp = MediaPlayer()
            // Play via USAGE_MEDIA so Android/ColorOS screen-share notification muting does not silence it
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(applicationContext, uri)
            mp.setOnCompletionListener { player ->
                try {
                    player.release()
                } catch (_: Exception) {
                }
            }
            mp.setOnErrorListener { player, _, _ ->
                try {
                    player.release()
                } catch (_: Exception) {
                }
                true
            }
            mp.setOnPreparedListener { player ->
                try {
                    player.start()
                } catch (_: Exception) {
                    player.release()
                }
            }
            mp.prepareAsync()
        } catch (_: Exception) {
        }
    }
}
