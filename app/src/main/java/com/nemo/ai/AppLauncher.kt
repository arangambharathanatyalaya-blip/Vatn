
package com.nemo.ai

import android.content.Context
import android.content.Intent

object AppLauncher {

    fun openApp(context: Context, appName: String): String {
        val pm = context.packageManager

        val apps = pm.getInstalledApplications(0)

        val match = apps.firstOrNull {
            val label = pm.getApplicationLabel(it).toString()
            label.equals(appName.trim(), ignoreCase = true)
        }

        if (match == null) {
            return "I couldn't find $appName on your tablet."
        }

        val launchIntent =
            pm.getLaunchIntentForPackage(match.packageName)

        return if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            "Opening $appName."
        } else {
            "$appName cannot be opened directly."
        }
    }
}
