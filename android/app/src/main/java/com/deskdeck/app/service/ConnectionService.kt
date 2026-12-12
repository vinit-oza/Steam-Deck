package com.deskdeck.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.deskdeck.app.DeskDeckApp
import com.deskdeck.app.MainActivity
import com.deskdeck.app.R
import com.deskdeck.app.net.PcStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Keeps the PC connection alive while DeskDeck is minimised or the screen is off.
 * Android only lets an app keep a network connection in the background from a foreground service,
 * which must show an ongoing notification. The notification has a Disconnect button.
 * Nothing here adds a listener: the phone still only dials out to its paired PC.
 */
class ConnectionService : Service() {
    private val app get() = application as DeskDeckApp
    private var watch: Job? = null
    private var netCb: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            userStopped = true
            app.connection.setActive(false)
            stopEverything()
            return START_NOT_STICKY
        }
        if (app.connection.pairedPc() == null) { stopEverything(); return START_NOT_STICKY }
        ensureChannel()
        val started = runCatching {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, build(app.connection.status.value),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
            )
        }
        if (started.isFailure) { stopEverything(); return START_NOT_STICKY }
        running = true
        app.connection.setActive(true)
        if (netCb == null) {
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = app.connection.retryNow()
            }
            runCatching { getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(cb); netCb = cb }
        }
        if (watch == null) {
            watch = app.appScope.launch {
                app.connection.status.collect { s ->
                    if (s is PcStatus.NotPaired) { stopEverything(); return@collect }
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(s))
                }
            }
        }
        // If Android kills the process, don't restart it in the background; opening the app reconnects.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        watch?.cancel(); watch = null
        unregisterNet()
        running = false
        super.onDestroy()
    }

    private fun stopEverything() {
        running = false
        watch?.cancel(); watch = null
        unregisterNet()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun unregisterNet() {
        netCb?.let { cb -> runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } }
        netCb = null
    }

    private fun build(s: PcStatus): Notification {
        val text = when (s) {
            is PcStatus.Connected -> "Connected to ${s.pcName}"
            is PcStatus.Connecting -> "Connecting to ${s.pcName}…"
            is PcStatus.Disconnected -> "Reconnecting to ${s.pcName}…"
            is PcStatus.Error -> "${s.pcName}: ${s.reason}"
            is PcStatus.Pairing -> "Pairing…"
            PcStatus.NotPaired -> "Not paired"
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ConnectionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_deck)
            .setContentTitle("DeskDeck")
            .setContentText(text)
            .setColor(0xFFFACC15.toInt())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(0, "Disconnect", stop)
            .build()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "PC connection", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while DeskDeck stays connected to your PC in the background"
                    setShowBadge(false)
                },
            )
        }
    }

    companion object {
        private const val CHANNEL = "connection"
        private const val NOTIFICATION_ID = 7
        private const val ACTION_STOP = "com.deskdeck.app.STOP_CONNECTION"
        @Volatile var running = false
            private set
        /** Set by the notification's Disconnect button; cleared the next time the app is opened. */
        @Volatile var userStopped = false

        /** Call only while the app is in the foreground (Android blocks background starts). */
        fun start(context: Context) {
            if (running || userStopped) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, ConnectionService::class.java)) }
        }
    }
}
