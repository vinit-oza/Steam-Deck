package com.deskdeck.app.share

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.deskdeck.app.DeskDeckApp
import com.deskdeck.app.files.UriFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Send to PC" in Android's share menu. Files go to the PC over Wi-Fi; plain text goes to the PC's
 * clipboard. Shows no screen of its own, only a short message.
 */
class ShareActivity : ComponentActivity() {
    private val app get() = application as DeskDeckApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = sharedUris(intent)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (app.connection.pairedPc() == null) { done("Pair DeskDeck with your PC first."); return }
        app.connection.setActive(true)
        app.appScope.launch {
            if (!app.connection.awaitConnected(10_000)) { done("Couldn't reach your PC. Is DeskDeck Companion running?"); return@launch }
            when {
                uris.isNotEmpty() -> {
                    val files = withContext(Dispatchers.IO) { uris.mapNotNull { UriFile.of(this@ShareActivity, it) } }
                    val err = app.connection.sendFiles(files)
                    done(err ?: "Sending ${files.size} file${if (files.size > 1) "s" else ""} to your PC…")
                }
                !text.isNullOrBlank() -> done(if (app.connection.sendTextToPc(text)) "Copied to your PC's clipboard." else "Couldn't send the text (too large, or the PC disconnected).")
                else -> done("Nothing to send.")
            }
        }
    }

    private fun done(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    @Suppress("DEPRECATION")
    private fun sharedUris(i: Intent): List<Uri> = when (i.action) {
        Intent.ACTION_SEND -> listOfNotNull(if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableExtra(Intent.EXTRA_STREAM))
        Intent.ACTION_SEND_MULTIPLE -> (if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)).orEmpty()
        else -> emptyList()
    }
}
