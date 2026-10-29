
package com.nemo.ai

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.SocketTimeoutException

object Cfg {
    fun p(c: Context): SharedPreferences =
        c.getSharedPreferences("nemo", Context.MODE_PRIVATE)

    val defaults = mapOf(
        "subject" to "all",
        "level" to "JEE and CBSE",
        "len" to "under 80 words",
        "lang" to "en-IN",
        "size" to "1",
        "sound" to "on",
        "voice" to "wake",
        "speed" to "fast",
        "pattern" to "hex"
    )

    val rows: List<Triple<String, String, List<Pair<String, String>>>> =
        listOf(
            Triple("Subject", "subject", listOf(
                "All" to "all",
                "Physics" to "Physics",
                "Chemistry" to "Chemistry",
                "Maths" to "Mathematics"
            )),
            Triple("Exam", "level", listOf(
                "JEE" to "JEE Main/Advanced",
                "CBSE" to "CBSE boards",
                "Both" to "JEE and CBSE"
            )),
            Triple("Answers", "len", listOf(
                "Short" to "under 80 words",
                "Detailed" to "detailed, step by step, up to 250 words"
            )),
            Triple("Language", "lang", listOf(
                "English" to "en-IN",
                "தமிழ்" to "ta-IN",
                "हिन्दी" to "hi-IN",
                "Tanglish" to "tanglish"
            )),
            Triple("Ball size", "size", listOf(
                "S" to "0.75",
                "M" to "1",
                "L" to "1.3"
            )),
            Triple("Voice replies", "sound", listOf(
                "On" to "on",
                "Off" to "off"
            )),
            Triple("Voice mode", "voice", listOf(
                "Wake word" to "wake",
                "Tap to talk" to "tap"
            )),
            Triple("Answer speed", "speed", listOf(
                "Fast" to "fast",
                "Smart" to "smart"
            ))
        )

    fun get(c: Context, k: String): String =
        p(c).getString(k, defaults[k]) ?: defaults[k]!!

    fun color(c: Context): Int =
        p(c).getInt("color", 0xFF4F7CFF.toInt())

    fun color2(c: Context): Int =
        p(c).getInt("color2", 0)

    fun glow(c: Context): Float =
        p(c).getInt("glow", 70) / 100f
}

fun mixColor(a: Int, b: Int, t: Float): Int =
    android.graphics.Color.rgb(
        (android.graphics.Color.red(a) * (1 - t) +
            android.graphics.Color.red(b) * t).toInt(),
        (android.graphics.Color.green(a) * (1 - t) +
            android.graphics.Color.green(b) * t).toInt(),
        (android.graphics.Color.blue(a) * (1 - t) +
            android.graphics.Color.blue(b) * t).toInt()
    )

object Brain {
    const val MODEL = "claude-sonnet-5-5"

    private val hist = ArrayList<Pair<String, String>>()

    private const val SYS = """You are Nemo, a friendly expert tutor for JEE Main/Advanced and CBSE/NCERT Class 11-12 Physics, Chemistry and Maths. Call the student 'sir' or 'vats'.

Reply with ONLY one JSON object, no markdown fences:
{"say":"short, accurate answer in plain text/unicode (no LaTeX), under 80 words, key steps/formulas",
"table":{"headers":[..],"rows":[[..]]},
"svg":"<svg viewBox='0 0 300 200'>..</svg>",
"model3d":{"atoms":[{"e":"C","x":0,"y":0,"z":0}],"bonds":[[0,1]],"shapes":[{"t":"sphere","x":0,"y":0,"z":0,"s":1,"c":"#4f7cff"}]}}

Include table/svg/model3d only when useful. You cannot make photos; only diagrams.

CBSE SYLLABUS RULES: For CBSE exams held in 2027, interpret "2027 syllabus" as the CBSE academic session 2026-27 unless the student specifies another session. Use https://cbseacademic.nic.in/curriculum_2027.html as the source of truth. Distinguish Class XI from Class XII and the subject. Do not invent deleted, added, or examinable topics. If you cannot verify a specific topic from the official curriculum, say so clearly. JEE syllabus is separate from CBSE syllabus."""

    @Synchronized
    fun clear() = hist.clear()

    private fun remember(user: String, assistant: String) {
        synchronized(hist) {
            hist.add("user" to user)
            hist.add("assistant" to assistant)
            while (hist.size > 12) hist.removeAt(0)
        }
    }

    fun nowText(): String =
        java.time.ZonedDateTime.now().format(
            java.time.format.DateTimeFormatter.ofPattern(
                "EEEE, d MMMM yyyy, h:mm a (zzzz)",
                java.util.Locale.ENGLISH
            )
        )

    private val EXAM = Regex(
        "\\b(jee|nta|neet|cuet|josaa|jossa|csab|iit|iits|nit|nits|cbse|ugc net|board exams?)\\b"
    )

    private val RECENT = Regex(
        "\\b(latest|news|current affairs|current|update|updates|date|dates|schedule|result|results|admit card|notification|registration|counselling|counseling|cut ?off|cut-off|answer key|announced|announcement|today|this year|session|attempt|changed|changes|syllabus|eligibility|new rules?|2026|2027|2028)\\b"
    )

    fun isNews(text: String): Boolean {
        val s = text.lowercase().trim()
        if (s.startsWith("quiz") || s.startsWith("formula sheet:")) {
            return false
        }

        val syllabusQuestion =
            Regex("\\b(syllabus|curriculum|deleted topics?|removed topics?|chapter list)\\b")
                .containsMatchIn(s) &&
            Regex("\\b(2027|2026-27|2026–27|cbse|class 11|class xi|class 12|class xii|physics|chemistry|mathematics|biology|computer science)\\b")
                .containsMatchIn(s)

        return Regex("\\bcurrent affairs\\b").containsMatchIn(s) ||
            syllabusQuestion ||
            (EXAM.containsMatchIn(s) && RECENT.containsMatchIn(s))
    }

    private fun langName(c: Context): String =
        when (Cfg.get(c, "lang")) {
            "ta-IN" -> "Tamil"
            "hi-IN" -> "Hindi"
            "tanglish" -> "Tanglish (Tamil written in English letters, a casual Tamil-English mix)"
            else -> "English"
        }

    private fun askGrounded(
        key: String,
        text: String,
        ctx: Context
    ): JSONObject? {
        val system =
            "You are Nemo, a friendly assistant for JEE and CBSE students. " +
            "Current date and time: ${nowText()}. Use Google Search to find " +
            "verified current information about JEE, NTA, CBSE and the official " +
            "CBSE 2026-27 syllabus. Prioritise official websites. Answer in " +
            "plain text under 180 words. Reply in ${langName(ctx)}."

        val body = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", part(system))
            )
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", part(text))
                )
            )
            .put(
                "tools",
                JSONArray().put(
                    JSONObject().put("google_search", JSONObject())
                )
            )
            .put(
                "generationConfig",
                JSONObject().put("maxOutputTokens", 2000)
            )

        for (m in listOf("gemini-flash-latest", "gemini-3.5-flash")) {
            try {
                val res = http(
                    "https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent",
                    mapOf("x-goog-api-key" to key),
                    body.toString(),
                    60000
                )

                if (res.first == 429) {
                    return JSONObject().put(
                        "say",
                        "Google is temporarily rate-limiting Nemo. Please wait about a minute, then try once again."
                    )
                }
                if (res.first == 401 || res.first == 403) {
                    return JSONObject().put(
                        "say",
                        "Nemo's Google API key was rejected. Check the key in Nemo settings."
                    )
                }
                if (res.first !in 200..299) continue

                val cand = JSONObject(res.second)
                    .getJSONArray("candidates")
                    .getJSONObject(0)

                val parts = cand.getJSONObject("content")
                    .getJSONArray("parts")

                val sb = StringBuilder()
                for (i in 0 until parts.length()) {
                    sb.append(parts.getJSONObject(i).optString("text"))
                }

                val names = LinkedHashSet<String>()
                val chunks = cand.optJSONObject("groundingMetadata")
                    ?.optJSONArray("groundingChunks")

                if (chunks != null) {
                    for (i in 0 until chunks.length()) {
                        val name = chunks.getJSONObject(i)
                            .optJSONObject("web")
                            ?.optString("title").orEmpty()
                        if (name.isNotBlank()) names.add(name)
                    }
                }

                val answer = sb.toString().trim()
                if (answer.isEmpty()) continue

                val full = if (names.isEmpty()) answer
                else answer + "\n\nSources: " +
                    names.take(3).joinToString(", ")

                remember(text, answer.take(300))

                return JSONObject().put("say", full)
            } catch (_: Exception) {
                return null
            }
        }
        return null
    }

    private fun sys(c: Context): String {
        val subject = Cfg.get(c, "subject").let {
            if (it == "all") "all subjects" else it
        }

        val language = langName(c)

        return SYS +
            "\nCurrent date and time: ${nowText()}." +
            "\nFor CBSE syllabus questions, use the official 2026-27 curriculum and distinguish Class XI, Class XII and JEE." +
            "\nFor recent news that cannot be verified, say so clearly." +
            "\nStudent preferences: focus $subject; exam: ${Cfg.get(c, "level")}; " +
            "answer length: ${Cfg.get(c, "len")}; reply in $language. " +
            "Keep formulas and technical terms in English." +
            "\nIf asked for a quiz or MCQ, add a quiz object with question, four options, answer index and explanation." +
            "\nIf the message starts with 'Formula sheet:', provide a formula table."
    }

    private fun http(
        url: String,
        headers: Map<String, String>,
        body: String,
        readMs: Int
    ): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 5000
            connection.readTimeout = minOf(readMs, 20000)
            connection.doOutput = true
            connection.setRequestProperty("content-type", "application/json")

            headers.forEach { (k, v) ->
                connection.setRequestProperty(k, v)
            }

            connection.outputStream.use {
                it.write(body.toByteArray(Charsets.UTF_8))
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val response = stream.bufferedReader().use { it.readText() }
            return code to response
        } finally {
            connection.disconnect()
        }
    }

    private fun part(text: String): JSONArray =
        JSONArray().put(JSONObject().put("text", text))

    private fun callClaude(
        key: String,
        model: String,
        system: String,
        text: String,
        maxTokens: Int = 1800
    ): Pair<Int, String> {
        val messages = JSONArray()

        hist.takeLast(4).forEach { (role, content) ->
            messages.put(
                JSONObject()
                    .put("role", role)
                    .put("content", content)
            )
        }

        messages.put(
            JSONObject()
                .put("role", "user")
                .put("content", text)
        )

        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", maxTokens)
            .put("system", system)
            .put("messages", messages)

        return http(
            "https://api.anthropic.com/v1/messages",
            mapOf(
                "x-api-key" to key,
                "anthropic-version" to "2023-06-01"
            ),
            body.toString(),
            120000
        )
    }

    private fun callGemini(
        key: String,
        model: String,
        system: String,
        text: String,
        lowThinking: Boolean,
        maxTokens: Int = 2500
    ): Pair<Int, String> {
        val contents = JSONArray()

        hist.takeLast(4).forEach { (role, content) ->
            contents.put(
                JSONObject()
                    .put("role", if (role == "user") "user" else "model")
                    .put("parts", part(content))
            )
        }

        contents.put(
            JSONObject()
                .put("role", "user")
                .put("parts", part(text))
        )

        val generation = JSONObject()
            .put("responseMimeType", "application/json")
            .put("maxOutputTokens", maxTokens)

        if (lowThinking) {
            generation.put(
                "thinkingConfig",
                JSONObject().put("thinkingLevel", "minimal")
            )
        }

        val body = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", part(system))
            )
            .put("contents", contents)
            .put("generationConfig", generation)

        return http(
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
            mapOf("x-goog-api-key" to key),
            body.toString(),
            120000
        )
    }

    /**
     * Generates detailed notes for the PDF feature.
     * Run this function on a background thread.
     */
    fun askPdf(ctx: Context, topic: String): JSONObject {
        val key = Cfg.p(ctx).getString("apiKey", "")!!.trim()

        if (key.isEmpty()) {
            return JSONObject()
                .put("title", "Nemo Study Notes")
                .put("body", "Please configure your AI API key in Nemo settings first.")
                .put("say", "Sir, please add your AI API key in Nemo settings first.")
        }

        val cleanTopic = topic.trim().ifBlank {
            "Motion in a Straight Line"
        }

        val language = langName(ctx)

        val system = """
You are Nemo, an expert CBSE and JEE Main/Advanced Class 11 and Class 12 tutor.

Create detailed, accurate study notes suitable for saving as a PDF.
Respond ONLY with a valid JSON object using this exact structure:
{"title":"Short PDF title","body":"Full notes as plain text"}

Topic: $cleanTopic
Preferred language: $language
Exam preference: ${Cfg.get(ctx, "level")}
Subject preference: ${Cfg.get(ctx, "subject")}

Requirements:
1. Start with an introduction and learning objectives.
2. Explain each concept from basic to advanced.
3. Include definitions, SI units, important laws and formulas where relevant.
4. Explain what each formula symbol means and when the formula applies.
5. Include step-by-step worked examples with calculations where relevant.
6. Include common mistakes, exam tips and quick revision points.
7. Include CBSE-style questions and JEE Main/Advanced practice questions with answers and explanations.
8. Use clear section headings and numbered lists.
9. Do not invent syllabus claims or unsupported facts.
10. Do not use Markdown tables, LaTeX delimiters or code fences.
11. The body must be detailed and substantial, not a short chat reply.
12. Escape quotation marks and line breaks correctly so the result is valid JSON.
13. Keep technical terms and formulas in English if the requested language is Tanglish.
""".trimIndent()

        val prompt =
            "Generate the complete PDF study notes now for: $cleanTopic. " +
            "Return the title and full notes in the required JSON object."

        val claude = key.startsWith("sk-ant")
        val models = if (claude) {
            listOf(MODEL)
        } else {
            listOf(
                "gemini-flash-lite-latest",
                "gemini-flash-latest"
            )
        }

        var lastCode = 0
        var lastMessage = "Could not generate the notes."

        for (model in models) {
            try {
                val response = if (claude) {
                    callClaude(
                        key = key,
                        model = model,
                        system = system,
                        text = prompt,
                        maxTokens = 7000
                    )
                } else {
                    callGemini(
                        key = key,
                        model = model,
                        system = system,
                        text = prompt,
                        lowThinking = true,
                        maxTokens = 7000
                    )
                }

                lastCode = response.first

                if (lastCode !in 200..299) {
                    lastMessage = try {
                        JSONObject(response.second)
                            .getJSONObject("error")
                            .getString("message")
                    } catch (_: Exception) {
                        "AI request failed with error $lastCode."
                    }
                    if (lastCode == 429) break
                    if (lastCode == 401 || lastCode == 403) break
                    continue
                }

                val rawText = if (claude) {
                    JSONObject(response.second)
                        .getJSONArray("content")
                        .getJSONObject(0)
                        .getString("text")
                } else {
                    val parts = JSONObject(response.second)
                        .getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts")

                    buildString {
                        for (i in 0 until parts.length()) {
                            append(parts.getJSONObject(i).optString("text"))
                        }
                    }
                }.trim()

                val start = rawText.indexOf('{')
                val end = rawText.lastIndexOf('}')

                if (start < 0 || end <= start) {
                    lastMessage = "The AI returned notes in an unexpected format."
                    continue
                }

                val parsed = try {
                    JSONObject(rawText.substring(start, end + 1))
                } catch (_: Exception) {
                    lastMessage = "The AI response could not be read. Please try again."
                    continue
                }

                val title = parsed.optString(
                    "title",
                    "$cleanTopic - Nemo Study Notes"
                ).ifBlank {
                    "$cleanTopic - Nemo Study Notes"
                }

                val body = parsed.optString("body").trim()

                if (body.length < 200) {
                    lastMessage = "The AI returned incomplete notes. Please try again."
                    continue
                }

                remember("Create PDF notes: $cleanTopic", "Generated study notes for $cleanTopic")

                return JSONObject()
                    .put("title", title)
                    .put("body", body)
                    .put("say", "Your detailed notes on $cleanTopic are ready.")
            } catch (e: Exception) {
                lastMessage = "Connection problem: ${e.javaClass.simpleName}"
            }
        }

        val error = when {
            lastCode == 429 ->
                "The AI service rate limit was reached. Please wait and try again."
            lastCode == 401 || lastCode == 403 ->
                "The API key was rejected. Check your AI key in Nemo settings."
            else -> lastMessage.take(300)
        }

        return JSONObject()
            .put("title", "$cleanTopic - Nemo Study Notes")
            .put("body", "")
            .put("say", "Sorry sir, I could not generate the PDF notes. $error")
            .put("pdfReady", false)
    }

    /**
     * Normal chat function.
     * Run on a background thread because it performs network requests.
     */
    fun ask(ctx: Context, text: String): JSONObject {
        val key = Cfg.p(ctx).getString("apiKey", "")!!.trim()

        if (key.isEmpty()) {
            return JSONObject().put(
                "say",
                "Sir, please add your AI key in Nemo settings first."
            )
        }

        val system = sys(ctx)
        val claude = key.startsWith("sk-ant")

        if (!claude && isNews(text)) {
            askGrounded(key, text, ctx)?.let { return it }
        }

        val fast = Cfg.get(ctx, "speed") == "fast"

        val models = when {
            claude -> listOf(MODEL)
            fast -> listOf(
                "gemini-flash-lite-latest",
                "gemini-flash-latest"
            )
            else -> listOf(
                "gemini-flash-latest",
                "gemini-flash-lite-latest"
            )
        }

        var code = 0
        var lastMessage = ""
        var lastError = ""

        for (model in models) {
            val response = try {
                if (claude) {
                    callClaude(key, model, system, text)
                } else {
                    val first = callGemini(
                        key, model, system, text, true, maxTokens = 1000
                    )
                    if (first.first == 400) {
                        callGemini(key, model, system, text, false, maxTokens = 1000)
                    } else {
                        first
                    }
                }
            } catch (e: Exception) {
                lastError = e.javaClass.simpleName
                code = 0
                // A timeout or network failure will usually affect every model.
                // Stop here instead of making a second slow request.
                if (e is SocketTimeoutException ||
                    e is java.net.UnknownHostException ||
                    e is java.net.ConnectException ||
                    e is java.io.IOException
                ) break
                continue
            }

            code = response.first

            if (code in 200..299) {
                try {
                    val json = JSONObject(response.second)

                    val answerText = if (claude) {
                        json.getJSONArray("content")
                            .getJSONObject(0)
                            .getString("text")
                    } else {
                        val parts = json.getJSONArray("candidates")
                            .getJSONObject(0)
                            .getJSONObject("content")
                            .getJSONArray("parts")

                        buildString {
                            for (i in 0 until parts.length()) {
                                append(parts.getJSONObject(i).optString("text"))
                            }
                        }
                    }

                    val result = try {
                        val start = answerText.indexOf('{')
                        val end = answerText.lastIndexOf('}')
                        if (start >= 0 && end > start) {
                            JSONObject(answerText.substring(start, end + 1))
                        } else {
                            JSONObject().put("say", answerText)
                        }
                    } catch (_: Exception) {
                        JSONObject().put("say", answerText)
                    }

                    remember(text, result.optString("say").ifEmpty { "ok" })

                    return result
                } catch (_: Exception) {
                    lastError = "BadReply"
                    code = 0
                    continue
                }
            }

            lastMessage = try {
                JSONObject(response.second)
                    .getJSONObject("error")
                    .getString("message")
            } catch (_: Exception) {
                ""
            }

            // A 429 means the project/model is rate-limited. Trying other models
            // immediately adds more traffic and can make the limit problem worse.
            if (code == 429) break
            if (code == 401 || code == 403) break
        }

        return JSONObject().put(
            "say",
            when {
                code == 0 ->
                    "Sorry sir, the AI is unavailable right now ($lastError). Please try again."
                code == 429 ->
                    "Google is temporarily rate-limiting Nemo. Please wait a little before trying again; switching API keys in the same project may not help."
                else ->
                    "Sorry sir, error $code. ${lastMessage.take(180)}"
            }
        )
    }
}
