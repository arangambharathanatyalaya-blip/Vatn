package com.nemo.ai

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/** Finds an app by its launcher label and opens it. */
object AppLauncher {

    private fun cleanName(value: String): String {
        return value.trim()
            .replace(Regex("^(?:hey\\s+)?nemo[,:]?\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(?:please\\s+)?(?:the|my)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+please[.!?]*$", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    fun openApp(context: Context, appName: String): String {
        val name = cleanName(appName)
        if (name.isBlank()) return "Which app should I open?"

        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val candidates = try {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_DEFAULT_ONLY)
        } catch (_: Exception) {
            emptyList()
        }

        val exact = candidates.firstOrNull { info ->
            pm.getApplicationLabel(info.activityInfo.applicationInfo)
                .toString().equals(name, ignoreCase = true)
        }
        val partial = candidates.firstOrNull { info ->
            pm.getApplicationLabel(info.activityInfo.applicationInfo)
                .toString().contains(name, ignoreCase = true)
        }
        val match = exact ?: partial
            ?: return "I couldn't find $name among the apps that can be opened on your tablet."

        val appInfo = match.activityInfo.applicationInfo
        val label = pm.getApplicationLabel(appInfo).toString()
        val launchIntent = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return "$label cannot be opened directly."

        return try {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            "Opening $label."
        } catch (_: Exception) {
            "I found $label, but Android couldn't open it. Please try again."
        }
    }

    /** Returns null for normal chat; returns a message when this is an open-app command. */
    fun handleCommand(context: Context, text: String): String? {
        val command = text.trim()
        val match = Regex(
            "^(?:(?:hey|hi)\\s+)?(?:nemo[,:]?\\s*)?(?:please\\s+)?(?:open|launch|start)\\s+(.+?)\\s*[.!?]*$",
            RegexOption.IGNORE_CASE
        ).find(command) ?: return null

        val requestedApp = cleanName(match.groupValues[1])
        if (requestedApp.isBlank()) return "Which app should I open?"
        return openApp(context, requestedApp)
    }
}
