package com.deskdeck.app

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import com.deskdeck.app.data.DisplaySettingsRepository
import com.deskdeck.app.data.KeystoreSecretBox
import com.deskdeck.app.data.LayoutRepository
import com.deskdeck.app.data.SharedPrefsPairingStore
import com.deskdeck.app.net.ConnectionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

class DeskDeckApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var layouts: LayoutRepository
        private set
    lateinit var connection: ConnectionManager
        private set
    lateinit var display: DisplaySettingsRepository
        private set

    override fun onCreate() {
        super.onCreate()
        layouts = LayoutRepository(File(filesDir, "layout.json"))
        display = DisplaySettingsRepository(this)
        connection = ConnectionManager(
            store = SharedPrefsPairingStore(this, KeystoreSecretBox()),
            scope = appScope,
            phoneName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            localNetworkAllowed = ::hasLocalNetworkPermission,
        )
    }

    /** Android 17+ asks the user before an app may talk to devices on the local network. */
    fun hasLocalNetworkPermission(): Boolean =
        Build.VERSION.SDK_INT < LOCAL_NETWORK_SDK ||
            checkSelfPermission(LOCAL_NETWORK_PERMISSION) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val LOCAL_NETWORK_SDK = 37
        @Suppress("InlinedApi")
        const val LOCAL_NETWORK_PERMISSION = Manifest.permission.ACCESS_LOCAL_NETWORK
    }
}
