package com.deskdeck.app.actions

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.deskdeck.app.model.LinkRules
import com.deskdeck.app.model.OpenLink
import com.deskdeck.app.model.OpenPhoneApp
import com.deskdeck.app.model.TileAction

/** Result shown to the user after a tap. */
sealed interface Outcome {
    val message: String
    data class Done(override val message: String) : Outcome
    data class Info(override val message: String) : Outcome
    data class Failed(override val message: String) : Outcome
}

/** Runs phone-side actions with documented, permission-free intents. Works with no PC connection. */
object PhoneActions {
    fun run(context: Context, action: TileAction): Outcome = when (action) {
        is OpenPhoneApp -> openApp(context, action)
        is OpenLink -> openLink(context, action)
        else -> Outcome.Failed("Not a phone action")
    }

    private fun openApp(context: Context, a: OpenPhoneApp): Outcome {
        val intent = context.packageManager.getLaunchIntentForPackage(a.packageName)
            ?: return Outcome.Failed("${a.appLabel} isn't installed or can't be opened. Edit the tile to pick another app.")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            Outcome.Done("Opened ${a.appLabel}")
        } catch (e: ActivityNotFoundException) {
            Outcome.Failed("${a.appLabel} couldn't be opened.")
        } catch (e: SecurityException) {
            Outcome.Failed("Android didn't allow opening ${a.appLabel}.")
        }
    }

    private fun openLink(context: Context, a: OpenLink): Outcome {
        val checked = when (val r = LinkRules.check(a.uri)) {
            is LinkRules.Result.Invalid -> return Outcome.Failed(r.message)
            is LinkRules.Result.Ok -> r
        }
        val uri = Uri.parse(checked.uri)
        val intent = Intent(if (checked.scheme == "tel") Intent.ACTION_DIAL else Intent.ACTION_VIEW, uri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            Outcome.Done("Opened link")
        } catch (e: ActivityNotFoundException) {
            Outcome.Failed("No app on this phone can open ${checked.scheme}: links.")
        } catch (e: SecurityException) {
            Outcome.Failed("Android didn't allow opening that link.")
        }
    }
}

data class LaunchableApp(val packageName: String, val label: String)

object InstalledApps {
    /** Apps with a launcher icon. Visible through the manifest <queries> entry, no QUERY_ALL_PACKAGES needed. */
    fun list(context: Context): List<LaunchableApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val infos = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        return infos
            .map { LaunchableApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }
}
