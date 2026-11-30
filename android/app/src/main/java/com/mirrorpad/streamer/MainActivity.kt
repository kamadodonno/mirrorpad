package com.mirrorpad.streamer

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mirrorpad.streamer.control.RemoteControlAccessibilityService
import com.mirrorpad.streamer.network.LocalEndpoint
import com.mirrorpad.streamer.notifications.MirrorNotificationListenerService
import com.mirrorpad.streamer.protocol.MirrorProtocol
import com.mirrorpad.streamer.service.MirrorStreamService
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        MirrorStreamService.refreshStatus(this)

        setContent {
            val colors = darkColorScheme(
                primary = Color(0xFF38BDF8),
                onPrimary = Color(0xFF082F49),
                secondary = Color(0xFF22D3EE),
                background = Color(0xFF0B1120),
                surface = Color(0xFF111827),
                surfaceVariant = Color(0xFF1E293B),
                error = Color(0xFFF87171)
            )
            MaterialTheme(colorScheme = colors) {
                MirrorPadScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        MirrorStreamService.refreshStatus(this)
    }
}

@Composable
private fun MirrorPadScreen() {
    val context = LocalContext.current
    val state by MirrorStreamService.uiState.collectAsStateWithLifecycle()

    var audioPref by remember { mutableStateOf(true) }
    var notifAudioPref by remember { mutableStateOf(true) }
    var relaySoundPref by remember { mutableStateOf(true) }
    var relayBannerPref by remember { mutableStateOf(true) }
    var controlPref by remember { mutableStateOf(true) }
    var multiTouchPref by remember { mutableStateOf(true) }
    var keepAwakePref by remember { mutableStateOf(false) }
    var expand43Pref by remember { mutableStateOf(false) }
    var maxResPref by remember { mutableIntStateOf(1280) }
    var fpsPref by remember { mutableIntStateOf(60) }

    LaunchedEffect(state.isStreaming) {
        if (state.isStreaming) {
            audioPref = state.audioEnabled
            notifAudioPref = state.includeNotificationAudio
            relaySoundPref = state.relayNotificationSound
            relayBannerPref = state.relayNotificationBanner
            controlPref = state.controlEnabled
            multiTouchPref = state.multiTouchEnabled
            keepAwakePref = state.keepAwakeEnabled
            expand43Pref = state.expand43Enabled
            maxResPref = state.maxResolution
            fpsPref = state.targetFps
        }
        while (true) {
            MirrorStreamService.refreshStatus(context)
            delay(2500)
        }
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val intent = Intent(context, MirrorStreamService::class.java).apply {
                action = MirrorStreamService.ACTION_START
                putExtra(MirrorStreamService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(MirrorStreamService.EXTRA_RESULT_DATA, result.data)
                putExtra(MirrorStreamService.EXTRA_AUDIO_ENABLED, audioPref)
                putExtra(MirrorStreamService.EXTRA_INCLUDE_NOTIF_AUDIO, notifAudioPref)
                putExtra(MirrorStreamService.EXTRA_RELAY_NOTIF_SOUND, relaySoundPref)
                putExtra(MirrorStreamService.EXTRA_RELAY_NOTIF_BANNER, relayBannerPref)
                putExtra(MirrorStreamService.EXTRA_CONTROL_ENABLED, controlPref)
                putExtra(MirrorStreamService.EXTRA_MULTI_TOUCH_ENABLED, multiTouchPref)
                putExtra(MirrorStreamService.EXTRA_KEEP_AWAKE, keepAwakePref)
                putExtra(MirrorStreamService.EXTRA_EXPAND_43, expand43Pref)
                putExtra(MirrorStreamService.EXTRA_MAX_RES, maxResPref)
                putExtra(MirrorStreamService.EXTRA_FPS, fpsPref)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }

    fun launchCapturePrompt() {
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val micGranted = perms[Manifest.permission.RECORD_AUDIO]
            ?: (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        if (!micGranted && audioPref) {
            audioPref = false
            Toast.makeText(
                context,
                "Audio permission denied — streaming video only",
                Toast.LENGTH_SHORT
            ).show()
        }
        if (state.isStreaming) {
            if (micGranted) {
                context.startService(
                    Intent(context, MirrorStreamService::class.java).apply {
                        action = MirrorStreamService.ACTION_TOGGLE_AUDIO
                        putExtra(MirrorStreamService.EXTRA_AUDIO_ENABLED, true)
                    }
                )
            }
        } else {
            launchCapturePrompt()
        }
    }

    fun requestPermissionsAndStart() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (audioPref &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        } else {
            launchCapturePrompt()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "MirrorPad",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = "Stream & multi-touch control on iPad Air (iOS 12+)",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8)
                    )
                }
                StatusBadge(active = state.isStreaming)
            }

            // Primary Stream Card
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val totalClients = state.nativeClientCount + state.webClientCount
                    Text(
                        text = if (state.isStreaming) {
                            if (totalClients > 0) "Streaming to $totalClients iPad" else "Waiting for iPad to connect..."
                        } else {
                            "Ready to Stream"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    Text(
                        text = if (state.isStreaming) {
                            "Resolution: ${state.videoWidth}×${state.videoHeight} • ${state.targetFps}fps • Native: ${state.nativeClientCount} • Web: ${state.webClientCount}"
                        } else {
                            "Connect your phone and iPad to the same Wi-Fi, or turn on your phone Hotspot and join it from the iPad."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8)
                    )

                    Button(
                        onClick = {
                            if (state.isStreaming) {
                                context.startService(
                                    Intent(context, MirrorStreamService::class.java).apply {
                                        action = MirrorStreamService.ACTION_STOP
                                    }
                                )
                            } else {
                                requestPermissionsAndStart()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isStreaming) Color(0xFFEF4444) else MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Icon(
                            imageVector = if (state.isStreaming) Icons.Rounded.Stop else Icons.Rounded.Cast,
                            contentDescription = null
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (state.isStreaming) "Stop Mirroring" else "Start Mirroring",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Network & Hotspot Card
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.WifiTethering,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Network & Hotspot Addresses",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        }
                        IconButton(onClick = { MirrorStreamService.refreshStatus(context) }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = Color(0xFF94A3B8))
                        }
                    }

                    if (state.endpoints.isEmpty()) {
                        Text(
                            text = "No Wi-Fi or Hotspot IP detected. Connect to Wi-Fi or turn on Portable Hotspot.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFBBF24)
                        )
                    } else {
                        state.endpoints.forEach { ep ->
                            EndpointRow(endpoint = ep, onCopy = { text ->
                                copyToClipboard(context, text)
                            })
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            try {
                                context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                            } catch (_: Exception) {
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Open Wi-Fi & Hotspot Settings")
                    }
                }
            }

            // Audio, Touch & Display Options Card
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Audio, Touch & Display Options",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )

                    ToggleRow(
                        icon = if (audioPref) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                        iconTint = if (audioPref) MaterialTheme.colorScheme.primary else Color(0xFF94A3B8),
                        title = "Stream Phone Audio",
                        subtitle = if (audioPref) {
                            "Internal audio only (Android labels permission 'Record audio')"
                        } else {
                            "Audio cancelled (video only, no audio permission needed)"
                        },
                        checked = audioPref,
                        onCheckedChange = { enabled ->
                            if (enabled && ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                audioPref = true
                                permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                            } else {
                                audioPref = enabled
                                if (state.isStreaming) {
                                    context.startService(
                                        Intent(context, MirrorStreamService::class.java).apply {
                                            action = MirrorStreamService.ACTION_TOGGLE_AUDIO
                                            putExtra(MirrorStreamService.EXTRA_AUDIO_ENABLED, enabled)
                                        }
                                    )
                                }
                            }
                        }
                    )

                    ToggleRow(
                        icon = Icons.Rounded.NotificationsActive,
                        iconTint = if (notifAudioPref) MaterialTheme.colorScheme.primary else Color(0xFF94A3B8),
                        title = "Capture System Notification Audio",
                        subtitle = "Includes notification & alarm audio usages in stream",
                        checked = notifAudioPref,
                        onCheckedChange = { enabled ->
                            notifAudioPref = enabled
                            if (state.isStreaming) {
                                context.startService(
                                    Intent(context, MirrorStreamService::class.java).apply {
                                        action = MirrorStreamService.ACTION_SET_NOTIFICATION_AUDIO
                                        putExtra(MirrorStreamService.EXTRA_INCLUDE_NOTIF_AUDIO, enabled)
                                    }
                                )
                            }
                        }
                    )

                    if (state.isStreaming && state.audioEnabled) {
                        FilledTonalButton(
                            onClick = {
                                audioPref = false
                                context.startService(
                                    Intent(context, MirrorStreamService::class.java).apply {
                                        action = MirrorStreamService.ACTION_TOGGLE_AUDIO
                                        putExtra(MirrorStreamService.EXTRA_AUDIO_ENABLED, false)
                                    }
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.VolumeOff, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Cancel Audio Stream Now")
                        }
                    }

                    ToggleRow(
                        icon = Icons.Rounded.TouchApp,
                        iconTint = if (controlPref) MaterialTheme.colorScheme.primary else Color(0xFF94A3B8),
                        title = "Allow iPad Remote Control",
                        subtitle = if (controlPref) "Taps, holds & swipes on iPad control phone" else "View-only mode",
                        checked = controlPref,
                        onCheckedChange = { enabled ->
                            controlPref = enabled
                            RemoteControlAccessibilityService.isControlAllowed = enabled
                            if (state.isStreaming) {
                                context.startService(
                                    Intent(context, MirrorStreamService::class.java).apply {
                                        action = MirrorStreamService.ACTION_SET_CONTROL
                                        putExtra(MirrorStreamService.EXTRA_CONTROL_ENABLED, enabled)
                                    }
                                )
                            }
                        }
                    )

                    ToggleRow(
                        icon = Icons.Rounded.TouchApp,
                        iconTint = if (multiTouchPref) MaterialTheme.colorScheme.secondary else Color(0xFF94A3B8),
                        title = "Multi-Touch & Touch-and-Hold",
                        subtitle = if (multiTouchPref) "Supports pinch, dual-touch & long hold" else "Single-finger touch mode",
                        checked = multiTouchPref,
                        onCheckedChange = { enabled ->
                            multiTouchPref = enabled
                            RemoteControlAccessibilityService.isMultiTouchAllowed = enabled
                            if (state.isStreaming) {
                                context.startService(
                                    Intent(context, MirrorStreamService::class.java).apply {
                                        action = MirrorStreamService.ACTION_SET_MULTI_TOUCH
                                        putExtra(MirrorStreamService.EXTRA_MULTI_TOUCH_ENABLED, enabled)
                                    }
                                )
                            }
                        }
                    )

                    ToggleRow(
                        icon = Icons.Rounded.LightMode,
                        iconTint = if (keepAwakePref) Color(0xFFFBBF24) else Color(0xFF94A3B8),
                        title = "Keep Phone Screen Awake",
                        subtitle = "Prevents 15s screen timeout while mirroring (also toggleable from iPad)",
                        checked = keepAwakePref,
                        onCheckedChange = { enabled ->
                            keepAwakePref = enabled
                            if (state.isStreaming) {
                                context.startService(
                                    Intent(context, MirrorStreamService::class.java).apply {
                                        action = MirrorStreamService.ACTION_SET_KEEP_AWAKE
                                        putExtra(MirrorStreamService.EXTRA_KEEP_AWAKE, enabled)
                                    }
                                )
                            }
                        }
                    )

                    ToggleRow(
                        icon = Icons.Rounded.AspectRatio,
                        iconTint = if (expand43Pref) MaterialTheme.colorScheme.secondary else Color(0xFF94A3B8),
                        title = "Expand Phone to 4:3 iPad Ratio",
                        subtitle = if (state.canExpand43) {
                            "Resizes display to 4:3 while mirroring and restores on stop"
                        } else {
                            "Unavailable without one-time ADB grant"
                        },
                        checked = expand43Pref,
                        onCheckedChange = { enabled ->
                            if (!state.canExpand43 && enabled) {
                                copyToClipboard(
                                    context,
                                    "adb shell pm grant com.mirrorpad.streamer android.permission.WRITE_SECURE_SETTINGS"
                                )
                                Toast.makeText(
                                    context,
                                    "Copied one-time ADB grant command to clipboard",
                                    Toast.LENGTH_LONG
                                ).show()
                                expand43Pref = false
                            } else {
                                expand43Pref = enabled
                                if (state.isStreaming) {
                                    context.startService(
                                        Intent(context, MirrorStreamService::class.java).apply {
                                            action = MirrorStreamService.ACTION_SET_EXPAND_43
                                            putExtra(MirrorStreamService.EXTRA_EXPAND_43, enabled)
                                        }
                                    )
                                }
                            }
                        }
                    )

                    Text(
                        text = "Stream Resolution",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color(0xFFCBD5E1)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(960 to "960p Fast", 1280 to "1280p", 1600 to "1600p HD").forEach { (res, label) ->
                            FilterChip(
                                selected = maxResPref == res,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    maxResPref = res
                                    if (state.isStreaming) {
                                        context.startService(
                                            Intent(context, MirrorStreamService::class.java).apply {
                                                action = MirrorStreamService.ACTION_SET_RESOLUTION
                                                putExtra(MirrorStreamService.EXTRA_MAX_RES, res)
                                            }
                                        )
                                    }
                                },
                                label = {
                                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        Text(
                                            text = label,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            )
                        }
                    }

                    Text(
                        text = "Frame Rate Target",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color(0xFFCBD5E1)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(30 to "30 fps", 60 to "60 fps", 120 to "120 fps").forEach { (fps, label) ->
                            FilterChip(
                                selected = fpsPref == fps,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    fpsPref = fps
                                    if (state.isStreaming) {
                                        context.startService(
                                            Intent(context, MirrorStreamService::class.java).apply {
                                                action = MirrorStreamService.ACTION_SET_FPS
                                                putExtra(MirrorStreamService.EXTRA_FPS, fps)
                                            }
                                        )
                                    }
                                },
                                label = {
                                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        Text(
                                            text = label,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.ScreenRotation,
                                contentDescription = null,
                                tint = if (state.canRotatePhone) Color(0xFF34D399) else Color(0xFFFBBF24)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("Remote Rotate Permission", color = Color.White, fontWeight = FontWeight.Medium)
                                Text(
                                    text = if (state.canRotatePhone) {
                                        "Ready — iPad Rotate button can switch Portrait/Landscape"
                                    } else {
                                        "Grant 'Modify system settings' so iPad can rotate your phone"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF94A3B8)
                                )
                            }
                        }
                        if (!state.canRotatePhone) {
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                                        data = Uri.fromParts("package", context.packageName, null)
                                    }
                                    context.startActivity(intent)
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Allow")
                            }
                        }
                    }
                }
            }

            // Notification Relay Card
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (state.notificationAccessReady) Icons.Rounded.CheckCircle else Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = if (state.notificationAccessReady) Color(0xFF34D399) else Color(0xFF38BDF8)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (state.notificationAccessReady) {
                                "Notification Relay: Active"
                            } else {
                                "Notification Sound & Banner Relay"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                    }
                    Text(
                        text = "Works without Developer Mode. Even when Android 15 hides/mutes notifications during screen sharing, MirrorPad plays a media chime and shows a banner on your iPad.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8)
                    )

                    ToggleRow(
                        icon = Icons.AutoMirrored.Rounded.VolumeUp,
                        iconTint = if (relaySoundPref) MaterialTheme.colorScheme.primary else Color(0xFF94A3B8),
                        title = "Relay Notification Sound",
                        subtitle = "Plays notification chime via media channel",
                        checked = relaySoundPref,
                        onCheckedChange = { enabled ->
                            relaySoundPref = enabled
                            MirrorNotificationListenerService.relayNotificationSound = enabled
                            if (state.isStreaming) {
                                context.startService(
                                    Intent(context, MirrorStreamService::class.java).apply {
                                        action = MirrorStreamService.ACTION_SET_NOTIFY_RELAY
                                        putExtra(MirrorStreamService.EXTRA_RELAY_NOTIF_SOUND, enabled)
                                        putExtra(MirrorStreamService.EXTRA_RELAY_NOTIF_BANNER, relayBannerPref)
                                    }
                                )
                            }
                        }
                    )

                    ToggleRow(
                        icon = Icons.Rounded.NotificationsActive,
                        iconTint = if (relayBannerPref) MaterialTheme.colorScheme.primary else Color(0xFF94A3B8),
                        title = "Show Notification Banner on iPad",
                        subtitle = "Displays brief toast on iPad when notifications arrive",
                        checked = relayBannerPref,
                        onCheckedChange = { enabled ->
                            relayBannerPref = enabled
                            MirrorNotificationListenerService.relayNotificationBanner = enabled
                            if (state.isStreaming) {
                                context.startService(
                                    Intent(context, MirrorStreamService::class.java).apply {
                                        action = MirrorStreamService.ACTION_SET_NOTIFY_RELAY
                                        putExtra(MirrorStreamService.EXTRA_RELAY_NOTIF_SOUND, relaySoundPref)
                                        putExtra(MirrorStreamService.EXTRA_RELAY_NOTIF_BANNER, enabled)
                                    }
                                )
                            }
                        }
                    )

                    FilledTonalButton(
                        onClick = {
                            try {
                                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                            } catch (_: Exception) {
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            if (state.notificationAccessReady) {
                                "Manage Notification Access"
                            } else {
                                "Enable Notification Access (No Dev Mode)"
                            }
                        )
                    }
                }
            }

            // Accessibility Service Card
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (state.accessibilityConnected) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = if (state.accessibilityConnected) Color(0xFF34D399) else Color(0xFFFBBF24)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (state.accessibilityConnected) {
                                "Remote Touch Service: Active"
                            } else {
                                "Remote Touch Service: Needs Setup"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                    }
                    Text(
                        text = if (state.accessibilityConnected) {
                            "Your iPad can tap, hold, multi-touch, drag, scroll, and keep screen awake."
                        } else {
                            "Enable 'MirrorPad Remote Touch Control' in Accessibility Settings so iPad taps control your phone."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Accessibility")
                        }
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                                context.startActivity(intent)
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("App Info")
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ToggleRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, color = Color.White, fontWeight = FontWeight.Medium)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8)
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun StatusBadge(active: Boolean) {
    Surface(
        color = if (active) Color(0xFF064E3B) else Color(0xFF1E293B),
        shape = RoundedCornerShape(999.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (active) Color(0xFF34D399) else Color(0xFF64748B))
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (active) "LIVE" else "IDLE",
                maxLines = 1,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }
    }
}

@Composable
private fun EndpointRow(endpoint: LocalEndpoint, onCopy: (String) -> Unit) {
    Surface(
        color = Color(0xFF1E293B),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (endpoint.isHotspotLikely) {
                        "Hotspot (${endpoint.interfaceName})"
                    } else {
                        "Wi-Fi (${endpoint.interfaceName})"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (endpoint.isHotspotLikely) Color(0xFF22D3EE) else Color(0xFF94A3B8)
                )
                IconButton(
                    onClick = { onCopy(endpoint.ip) },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copy IP",
                        modifier = Modifier.size(16.dp),
                        tint = Color(0xFFCBD5E1)
                    )
                }
            }
            Text(
                text = "iPad App IP: ${endpoint.ip}:${MirrorProtocol.TCP_PORT}",
                fontFamily = FontFamily.Monospace,
                color = Color.White,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Safari Web Fallback: http://${endpoint.ip}:${MirrorProtocol.WEB_PORT}",
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF38BDF8)
            )
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("MirrorPad", text))
    Toast.makeText(context, "Copied $text", Toast.LENGTH_SHORT).show()
}
