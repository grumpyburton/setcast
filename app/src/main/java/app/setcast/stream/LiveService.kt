package app.setcast.stream

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import app.setcast.MainActivity
import app.setcast.R
import app.setcast.SetCastApp
import app.setcast.data.INPUT_APP
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Keeps the app running with the screen off. The work itself lives in [LiveEngine]. */
class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as SetCastApp
    private var cpuLock: PowerManager.WakeLock? = null
    private var screenLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var watching = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val consent = intent?.getParcelableExtraCompat(EXTRA_CONSENT)
        if (intent?.action == ACTION_STOP) app.engine.run { stopLive(); stopRecording(); releaseProjection() }
        try {
            startForeground(NOTIFICATION_ID, notification(app.engine.state.value), types(consent != null))
        } catch (_: Exception) {
            app.engine.alert("Android blocked background streaming. Keep SetCast open during your set.")
            stopSelf()
            return START_NOT_STICKY
        }
        if (consent != null) {
            runCatching {
                getSystemService(MediaProjectionManager::class.java).getMediaProjection(android.app.Activity.RESULT_OK, consent)
            }.getOrNull()?.let(app.engine::onProjection)
        }
        if (!watching) watch()
        return START_NOT_STICKY
    }

    private fun watch() {
        watching = true
        scope.launch {
            combine(app.engine.state, app.engine.recorder.converting, app.engine.audio.status, app.settings.flow) { st, converting, _, cfg ->
                val projecting = app.engine.audio.projection != null
                Triple(st, st.busy || converting > 0 || projecting, st.busy && projecting && cfg.inputKey == INPUT_APP)
            }.distinctUntilChanged().collect { (st, needed, keepScreen) ->
                if (!needed) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collect
                }
                holdLocks(st.busy, keepScreen)
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(st))
            }
        }
    }

    @Suppress("DEPRECATION", "WakelockTimeout")
    private fun holdLocks(busy: Boolean, keepScreen: Boolean) {
        val power = getSystemService(PowerManager::class.java)
        if (busy && cpuLock == null) {
            cpuLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "setcast:live").apply { acquire() }
            val mode = if (Build.VERSION.SDK_INT >= 34) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = applicationContext.getSystemService(WifiManager::class.java).createWifiLock(mode, "setcast:live").apply { acquire() }
        } else if (!busy) {
            cpuLock?.release(); cpuLock = null
            wifiLock?.release(); wifiLock = null
        }
        // App audio capture ends when the device locks, and the DJ app is in front of ours, so a
        // window flag can't help. A dim lock keeps the screen on at low brightness.
        if (keepScreen && screenLock == null) {
            screenLock = power.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "setcast:app-audio").apply { acquire() }
        } else if (!keepScreen) {
            screenLock?.release(); screenLock = null
        }
    }

    private fun types(withConsent: Boolean): Int {
        fun ok(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        var t = 0
        if (ok(Manifest.permission.RECORD_AUDIO) && Build.VERSION.SDK_INT >= 30) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (ok(Manifest.permission.CAMERA) && Build.VERSION.SDK_INT >= 30 && app.settings.value.videoKind.usesCamera)
            t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        if (withConsent || app.engine.audio.projection != null) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        return t
    }

    private fun notification(st: LiveState): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Live status", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, LiveService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val title = when {
            st.onAir -> "Live on " + st.servers.filter { it.status == LinkStatus.LIVE }.joinToString { it.name }
            st.live -> if (st.servers.any { it.everConnected }) "Reconnecting" else "Connecting"
            st.recording -> "Recording"
            app.engine.recorder.converting.value > 0 -> "Saving your recording"
            else -> "Listening to app audio"
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(if (st.live && st.recording) "Also recording to this device" else null)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                if (st.startedAt > 0) {
                    setUsesChronometer(true)
                    setWhen(System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtime() - st.startedAt))
                }
                if (st.busy || app.engine.audio.projection != null)
                    addAction(Notification.Action.Builder(null, "Stop", stop).build())
            }
            .build()
    }

    override fun onDestroy() {
        holdLocks(busy = false, keepScreen = false)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "live"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "app.setcast.STOP"
        private const val EXTRA_CONSENT = "consent"

        /** Also refreshes the service types when the picture source changes. */
        fun start(context: Context, projectionConsent: Intent? = null) {
            val intent = Intent(context, LiveService::class.java).putExtra(EXTRA_CONSENT, projectionConsent)
            runCatching { context.startForegroundService(intent) }
        }

        @Suppress("DEPRECATION")
        private fun Intent.getParcelableExtraCompat(name: String): Intent? =
            if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(name, Intent::class.java) else getParcelableExtra(name)
    }
}
