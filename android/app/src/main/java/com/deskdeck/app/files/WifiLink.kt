package com.deskdeck.app.files

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build

/**
 * The phone's Wi-Fi link, e.g. "Wi-Fi 6 · 5 GHz · link 1201 Mbps" and, on a second line, the speed a
 * transfer can hope for. The link rate is the radio's negotiated rate; real file transfers usually reach
 * about half of it. Null when not on Wi-Fi.
 */
fun wifiLinkSummary(context: Context): String? {
    val info = wifiInfo(context) ?: return null
    val mbps = info.linkSpeed.takeIf { it > 0 } ?: return null
    val band = when (info.frequency) {
        in 2400..2500 -> "2.4 GHz"
        in 4900..5900 -> "5 GHz"
        in 5925..7125 -> "6 GHz"
        else -> null
    }
    val std = if (Build.VERSION.SDK_INT >= 30) when (info.wifiStandard) {
        ScanResultStandards.N -> "Wi-Fi 4"
        ScanResultStandards.AC -> "Wi-Fi 5"
        ScanResultStandards.AX -> "Wi-Fi 6"
        ScanResultStandards.BE -> "Wi-Fi 7"
        else -> null
    } else null
    val parts = listOfNotNull(std, band, "link $mbps Mbps")
    val tip = if (band == "2.4 GHz") "\nUse 5 GHz Wi-Fi for more speed." else ""
    return parts.joinToString(" · ") + "\nUp to about ${mbps / 2 / 8} MB/s on this link" + tip
}

private object ScanResultStandards {
    const val N = 4
    const val AC = 5
    const val AX = 6
    const val BE = 8
}

@Suppress("DEPRECATION")
private fun wifiInfo(context: Context): WifiInfo? = runCatching {
    if (Build.VERSION.SDK_INT >= 31) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return null
        caps.transportInfo as? WifiInfo
    } else {
        context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.takeIf { it.networkId != -1 }
    }
}.getOrNull()

/** Keeps the last speed test in the app's private settings. */
class PrefsSpeedStore(context: Context) : com.deskdeck.app.net.SpeedStore {
    private val prefs = context.getSharedPreferences("transfer", Context.MODE_PRIVATE)

    override fun load(): com.deskdeck.app.net.SpeedResult? {
        if (!prefs.contains("up1")) return null
        return com.deskdeck.app.net.SpeedResult(
            prefs.getFloat("up1", 0f).toDouble(), prefs.getFloat("up4", 0f).toDouble(),
            prefs.getFloat("down1", 0f).toDouble(), prefs.getFloat("down4", 0f).toDouble(), prefs.getLong("at", 0),
        ).takeIf { it.complete }
    }

    override fun save(r: com.deskdeck.app.net.SpeedResult) {
        prefs.edit().putFloat("up1", r.up1.toFloat()).putFloat("up4", r.up4.toFloat()).putFloat("down1", r.down1.toFloat())
            .putFloat("down4", r.down4.toFloat()).putLong("at", r.atMs).apply()
    }
}
