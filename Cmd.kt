package com.nemo.ai

import android.content.Context

/**
 * Voice/typed settings commands, so you can customise Nemo just by talking:
 *  "I'm going to study" / "let's study physics"  -> Study mode
 *  "I'm done studying" / "chill mode"             -> Chill mode (jovial buddy, no study talk)
 *  "call me bro", "be witty", "more emojis", "speak in tamil", "speak slower", "mute" ...
 * Returns (text to show, short line to speak) or null when the text is not a settings command.
 */
object Cmd {
    private val I = RegexOption.IGNORE_CASE
    private val STUDY_ON = Regex("\\b(?:i(?:'m| am)?\\s*(?:going to|gonna|will|want to|about to|ready to|need to)\\s*study|let'?s study|lets study|study mode(?: on)?|start(?:ing)?\\s*(?:to\\s*)?study(?:ing)?|time to study|study time|let me study|going to study)\\b", I)
    private val CHILL_ON = Regex("\\b(?:done (?:with )?studying|finished studying|stop(?:ped)? studying|study (?:mode )?(?:off|over|done)|chill mode|break time|take a break|taking a break|i'?m done for (?:today|now)|let'?s chill|lets chill|free time|relax mode)\\b", I)
    private val SUBJ = Regex("\\b(physics|chemistry|maths?|mathematics)\\b", I)
    private val NICK = Regex("^(?:hey\\s+)?(?:nemo[, ]+)?(?:please\\s+)?(?:call me|you can call me|address me as|my name is)\\s+([\\p{L}][\\p{L} ]{0,18})$", I)
    private val PERS = Regex("\\b(?:be|act|talk|become|go|sound)\\s+(?:a bit |more |very )?(jovial|funny|cheerful|witty|sarcastic|hype|energetic|calm|gentle)\\b", I)
    private val MORE_EMO = Regex("\\b(?:more|max|maximum|lots of|add more|use more)\\s+emojis?\\b|\\bemojis? (?:max|maximum)\\b", I)
    private val LESS_EMO = Regex("\\b(?:less|fewer|no|stop)\\s+emojis?\\b", I)
    private val LANG = Regex("\\b(?:speak|talk|reply|answer|respond)\\s+(?:to me\\s+)?in\\s+(english|tamil|hindi|tanglish)\\b", I)
    private val MUTE = Regex("\\b(?:mute|be quiet|stop talking|voice off|voice replies off)\\b", I)
    private val UNMUTE = Regex("\\b(?:unmute|voice on|voice replies on|start talking)\\b", I)
    private val SPEED = Regex("\\bspeak (slower|faster|normal)\\b", I)
    private val SHORT = Regex("\\b(?:short|brief)\\s+answers?\\b", I)
    private val LONG = Regex("\\bdetailed\\s+answers?\\b", I)
    private val FMT = Regex("\\banswers?\\s+(?:in|as)\\s+(pdf|picture|chat)\\b|\\b(no pdf|chat only)\\b", I)

    private fun set(c: Context, k: String, v: String) { Cfg.p(c).edit().putString(k, v).apply() }

    fun handle(c: Context, text: String): Pair<String, String>? {
        val t = text.trim().trimEnd('.', '!')
        if (t.length > 90 || t.endsWith("?")) return null
        val n = Cfg.get(c, "nick")

        if (CHILL_ON.containsMatchIn(t)) {
            set(c, "mode", "chill")
            return "# 😎 Chill mode ON\n• Phew, nice work $n! 🎉 Break time\n• I'm your fun buddy again 🤪 Ask me anything or just chat!" to
                "Chill mode on! Nice work $n. Break time!"
        }
        if (STUDY_ON.containsMatchIn(t)) {
            set(c, "mode", "study")
            val sub = SUBJ.find(t)?.value?.lowercase()
            val name = when {
                sub == null -> null
                sub.startsWith("phy") -> "Physics"
                sub.startsWith("chem") -> "Chemistry"
                else -> "Mathematics"
            }
            if (name != null) set(c, "subject", name)
            return ("# 📚 Study mode ON\n• Let's gooo $n! 🔥" + (if (name != null) " Focus: **$name** ⚡" else "") +
                "\n• Ask me anything, I will be strict but sweet 😄\n• Say **timer 45 min** for a focus timer ⏱️\n• Say **I'm done studying** when you want to chill 😎") to
                "Study mode on! Let's go $n!"
        }
        NICK.matchEntire(t)?.let { m ->
            val name = m.groupValues[1].trim()
            if (name.lowercase() in setOf("later", "back", "tomorrow", "now", "tonight", "soon", "maybe", "please", "tomorrow morning")) return null
            set(c, "nick", name)
            return "# 😄 Done!\n• I will call you **$name** from now on 🤝" to "Okay, I will call you $name!"
        }
        PERS.find(t)?.let { m ->
            val v = when (m.groupValues[1].lowercase()) {
                "witty", "sarcastic" -> "witty"
                "hype", "energetic" -> "hype"
                "calm", "gentle" -> "calm"
                else -> "jovial"
            }
            set(c, "persona", v)
            return "# 🎭 Personality changed\n• I am now **$v** 😉" to "Okay, I am $v now!"
        }
        if (MORE_EMO.containsMatchIn(t)) {
            set(c, "emoji", if (Cfg.get(c, "emoji") == "few") "lots" else "max")
            return "# 🤩 More emojis!\n• Emoji level: **${Cfg.get(c, "emoji")}** 🎉🎉" to "More emojis it is!"
        }
        if (LESS_EMO.containsMatchIn(t)) {
            set(c, "emoji", "few")
            return "# 🙂 Fewer emojis\n• Emoji level: **few**" to "Okay, fewer emojis."
        }
        LANG.find(t)?.let { m ->
            val (code, nm) = when (m.groupValues[1].lowercase()) {
                "tamil" -> "ta-IN" to "Tamil"
                "hindi" -> "hi-IN" to "Hindi"
                "tanglish" -> "tanglish" to "Tanglish"
                else -> "en-IN" to "English"
            }
            set(c, "lang", code)
            return "# 🗣️ Language changed\n• Now speaking **$nm** 👍" to "Okay, now speaking $nm."
        }
        if (UNMUTE.containsMatchIn(t)) { set(c, "sound", "on"); return "# 🔊 Voice ON\n• I can talk again 😄" to "I am back!" }
        if (MUTE.containsMatchIn(t)) { set(c, "sound", "off"); return "# 🔇 Voice OFF\n• I will type only. Say **voice on** to hear me again 🤐" to "" }
        SPEED.find(t)?.let { m ->
            val v = when (m.groupValues[1].lowercase()) { "slower" -> "0.85"; "faster" -> "1.2"; else -> "1" }
            set(c, "vspeed", v)
            return "# 🎙️ Voice speed set\n• **${m.groupValues[1].lowercase()}** ✅" to "Okay!"
        }
        if (SHORT.containsMatchIn(t)) { set(c, "len", "under 80 words"); return "# ✂️ Short answers\n• Quick and snappy from now on ⚡" to "Short answers it is!" }
        if (LONG.containsMatchIn(t)) { set(c, "len", "detailed, step by step, up to 250 words"); return "# 📖 Detailed answers\n• Step by step from now on 🧠" to "Detailed answers it is!" }
        FMT.find(t)?.let { m ->
            val w = (m.groups[1]?.value ?: m.groups[2]?.value ?: "").lowercase()
            val v = when (w) { "pdf" -> "pdf"; "picture" -> "picture"; else -> "chat" }
            set(c, "format", v)
            return "# 📄 Answer format\n• Answers will come as **$v** ✅" to "Okay!"
        }
        return null
    }
}
