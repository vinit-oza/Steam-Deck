package com.deskdeck.app

import android.content.pm.ActivityInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.deskdeck.app.ui.DeskDeckRoot
import com.deskdeck.app.ui.DeskDeckTheme
import com.deskdeck.app.ui.LocalGlassQuality
import com.deskdeck.app.ui.glassQualityFor
import com.deskdeck.app.net.PcStatus
import com.deskdeck.app.service.ConnectionService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app get() = application as DeskDeckApp
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var statusWatch: Job? = null
    private val clipboardHooks = object : com.deskdeck.app.ui.ClipboardHooks {
        override val fromPc get() = app.clipFromPc
        override fun setSync(on: Boolean) = app.setClipboardSync(on)
        override suspend fun sendNow() = app.pushPhoneClipboard(force = true)
    }

    private val localNetworkRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        app.connection.retryNow()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // A desk clock should stay on while it's in front.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        val quality = glassQualityFor(this)
        // The rotate button on the main screen switches between landscape and portrait (either way up).
        applyOrientation(app.display.settings.value.portrait)
        lifecycleScope.launch {
            app.display.settings.map { it.portrait }.distinctUntilChanged().collect { applyOrientation(it) }
        }
        setContent {
            CompositionLocalProvider(LocalGlassQuality provides quality) {
                DeskDeckTheme {
                    DeskDeckRoot(app.layouts, app.connection, app.display, requestLocalNetwork = ::requestLocalNetwork, clipboard = clipboardHooks)
                }
            }
        }
        if (!app.hasLocalNetworkPermission() && app.connection.pairedPc() != null) requestLocalNetwork()
    }

    private fun applyOrientation(portrait: Boolean) {
        val want = if (portrait) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (requestedOrientation != want) requestedOrientation = want
    }

    private val notificationRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private var askedNotifications = false

    /** Without this permission the background connection still works; only the notification is hidden. */
    private fun askForNotificationsOnce() {
        if (askedNotifications || Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return
        askedNotifications = true
        notificationRequest.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun requestLocalNetwork() {
        if (Build.VERSION.SDK_INT >= DeskDeckApp.LOCAL_NETWORK_SDK) localNetworkRequest.launch(DeskDeckApp.LOCAL_NETWORK_PERMISSION)
    }

    override fun onStart() {
        super.onStart()
        ConnectionService.userStopped = false
        app.connection.setActive(true)
        app.connection.setForeground(true)
        // Once paired, a foreground service keeps the connection open when the app is minimised.
        statusWatch = app.appScope.launch {
            app.connection.status.collect { s ->
                if (s !is PcStatus.NotPaired && s !is PcStatus.Pairing && app.connection.pairedPc() != null) {
                    askForNotificationsOnce()
                    ConnectionService.start(this@MainActivity)
                }
            }
        }
        val cm = getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = app.connection.retryNow()
        }
        runCatching { cm.registerDefaultNetworkCallback(cb); networkCallback = cb }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Coming back to DeskDeck after copying something elsewhere: send it to the PC if sync is on.
        if (hasFocus) app.appScope.launch { app.pushPhoneClipboard(force = false) }
    }

    override fun onStop() {
        networkCallback?.let { cb -> runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } }
        networkCallback = null
        statusWatch?.cancel(); statusWatch = null
        app.connection.setForeground(false)
        // Stay connected in the background while the service runs; otherwise pause as before.
        if (!ConnectionService.running) app.connection.setActive(false)
        super.onStop()
    }
}
