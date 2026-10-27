package com.nemo.ai

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Remembers only the LAST question and answer, for the double-tap "previous chat" feature. */
object History {
    private fun file(c: Context) = File(c.filesDir, "last_chat.json")

    @Synchronized fun save(c: Context, q: String, o: JSONObject) {
        File(c.filesDir, "history.json").delete()   // remove the old long history if it exists
        // Never store a generated picture inside the history file (it is big and already saved in the gallery).
        val slim = JSONObject(o.toString()).apply { remove("image"); remove("imgPath"); remove("imgMime"); remove("mime") }
        file(c).writeText(JSONObject().put("q", q).put("o", slim.toString()).toString())
    }

    @Synchronized fun last(c: Context): JSONObject? {
        val f = file(c)
        if (!f.exists()) return null
        return try { JSONObject(f.readText()) } catch (e: Exception) { null }
    }
}
