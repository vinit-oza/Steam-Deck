package com.deskdeck.app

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

class MainActivity : ComponentActivity() {
    private val app get() = application as DeskDeckApp
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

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
        setContent {
            CompositionLocalProvider(LocalGlassQuality provides quality) {
                DeskDeckTheme {
                    DeskDeckRoot(app.layouts, app.connection, app.display, requestLocalNetwork = ::requestLocalNetwork)
                }
            }
        }
        if (!app.hasLocalNetworkPermission() && app.connection.pairedPc() != null) requestLocalNetwork()
    }

    private fun requestLocalNetwork() {
        if (Build.VERSION.SDK_INT >= DeskDeckApp.LOCAL_NETWORK_SDK) localNetworkRequest.launch(DeskDeckApp.LOCAL_NETWORK_PERMISSION)
    }

    override fun onStart() {
        super.onStart()
        app.connection.setActive(true)
        val cm = getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = app.connection.retryNow()
        }
        runCatching { cm.registerDefaultNetworkCallback(cb); networkCallback = cb }
    }

    override fun onStop() {
        networkCallback?.let { cb -> runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } }
        networkCallback = null
        app.connection.setActive(false)
        super.onStop()
    }
}
