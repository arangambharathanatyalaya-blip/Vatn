package com.nemo.ai

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.media.AudioManager

/** Converts explicit user commands into permitted Android navigation and accessibility actions. */
object DeviceControl {
    private val prefix = Regex("^(?:(?:hey|hi)\\s+)?(?:nemo[, :]?\\s*)?(?:please\\s+)?", RegexOption.IGNORE_CASE)

    fun handle(context: Context, raw: String): String? {
        val text = prefix.replaceFirst(raw.trim(), "").trim().trimEnd('.', '!')
        if (text.isBlank()) return null
        val access = NemoAccess.inst

        fun unavailable(): String = "Nemo's device-control permission is not active. Please enable Nemo under Settings → Accessibility."
        fun result(ok: Boolean, success: String, failed: String): String = if (ok) success else failed

        when {
            // Media volume is controlled locally through Android AudioManager.
            Regex("^(?:increase|raise|turn up|volume up|make .* louder|louder)$", RegexOption.IGNORE_CASE).matches(text) -> {
                return changeVolume(context, 1, null)
            }
            Regex("^(?:decrease|lower|turn down|volume down|make .* quieter|quieter)$", RegexOption.IGNORE_CASE).matches(text) -> {
                return changeVolume(context, -1, null)
            }
            Regex("^(?:mute|mute the (?:tablet|device)|silence the (?:tablet|device))$", RegexOption.IGNORE_CASE).matches(text) -> {
                return changeVolume(context, 0, 0)
            }
            Regex("^(?:unmute|restore volume|normal volume)$", RegexOption.IGNORE_CASE).matches(text) -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                return changeVolume(context, 0, (am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 2).coerceAtLeast(1))
            }
            Regex("^(?:set )?volume(?: to)?\\s+(\\d{1,3})(?:\\s*%| percent)?$", RegexOption.IGNORE_CASE).matches(text) -> {
                val percent = Regex("(\\d{1,3})").find(text)?.value?.toIntOrNull()?.coerceIn(0, 100) ?: 0
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val target = (am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * percent / 100f).toInt()
                return changeVolume(context, 0, target, "Volume set to $percent percent.")
            }
            Regex("^(go )?back$|^previous screen$", RegexOption.IGNORE_CASE).matches(text) ->
                return if (access == null) unavailable() else result(access.global("back"), "Going back.", "Android did not allow that action.")
            Regex("^(go )?home$|^home screen$", RegexOption.IGNORE_CASE).matches(text) ->
                return if (access == null) unavailable() else result(access.global("home"), "Going to the home screen.", "Android did not allow that action.")
            Regex("^(show )?(recent apps|app switcher)$", RegexOption.IGNORE_CASE).matches(text) ->
                return if (access == null) unavailable() else result(access.global("recents"), "Showing recent apps.", "Could not open recent apps.")
            Regex("^(show |open )?(notifications|notification panel)$", RegexOption.IGNORE_CASE).matches(text) ->
                return if (access == null) unavailable() else result(access.global("notifications"), "Opening notifications.", "Could not open notifications.")
            Regex("^(show |open )?(quick settings|control panel)$", RegexOption.IGNORE_CASE).matches(text) ->
                return if (access == null) unavailable() else result(access.global("quick_settings"), "Opening quick settings.", "Could not open quick settings.")
            Regex("^scroll (down|up)$", RegexOption.IGNORE_CASE).matches(text) -> {
                val down = text.endsWith("down", true)
                return if (access == null) unavailable() else result(access.scroll(down), "Scrolling ${if (down) "down" else "up"}.", "I couldn't scroll this screen.")
            }
            Regex("^swipe (left|right|up|down)$", RegexOption.IGNORE_CASE).matches(text) -> {
                val dir = text.substringAfterLast(' ').lowercase()
                return if (access == null) unavailable() else result(access.swipe(dir), "Swiping $dir.", "I couldn't perform that swipe.")
            }
            Regex("^(?:tap|click|press)\\s+.+$", RegexOption.IGNORE_CASE).matches(text) -> {
                val label = text.replaceFirst(Regex("^(tap|click|press)\\s+", RegexOption.IGNORE_CASE), "")
                return if (access == null) unavailable() else result(access.clickText(label), "Tapping $label.", "I couldn't find a tappable item named $label on this screen.")
            }
            Regex("^(?:type|enter|write)\\s+.+$", RegexOption.IGNORE_CASE).matches(text) -> {
                val value = text.replaceFirst(Regex("^(type|enter|write)\\s+", RegexOption.IGNORE_CASE), "")
                return if (access == null) unavailable() else result(access.typeText(value), "Typed the text into the focused field.", "I couldn't find an editable text field. Tap the field first.")
            }
            Regex("^(open )?(wifi|wi-fi|bluetooth|display|sound|accessibility|settings)$", RegexOption.IGNORE_CASE).matches(text) -> {
                val key = text.lowercase().removePrefix("open ").trim()
                val action = when (key) {
                    "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
                    "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                    "display" -> Settings.ACTION_DISPLAY_SETTINGS
                    "sound" -> Settings.ACTION_SOUND_SETTINGS
                    "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                    else -> Settings.ACTION_SETTINGS
                }
                return try {
                    context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    "Opening $key settings. Android may require you to confirm changes there."
                } catch (_: Exception) { "I couldn't open $key settings." }
            }
        }
        return null
    }

    private fun changeVolume(context: Context, delta: Int, absolute: Int?, successMessage: String? = null): String {
        return try {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            val target = (absolute ?: (current + delta)).coerceIn(0, max)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
            successMessage ?: when {
                target == 0 -> "Media volume muted."
                delta > 0 -> "Increasing media volume."
                delta < 0 -> "Decreasing media volume."
                else -> "Media volume restored."
            }
        } catch (_: SecurityException) {
            "Android did not allow Nemo to change the media volume."
        } catch (_: Exception) {
            "I couldn't change the tablet's media volume."
        }
    }

}
