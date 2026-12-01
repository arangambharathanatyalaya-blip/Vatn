package com.nemo.ai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * User-invoked device interaction for Nemo. Actions run only after a direct user command.
 * Screen text is read only when requested; no background screen recording is performed.
 */
class NemoAccess : AccessibilityService() {
    companion object {
        @Volatile var inst: NemoAccess? = null
    }

    override fun onServiceConnected() { inst = this }
    override fun onUnbind(intent: Intent?): Boolean { inst = null; return super.onUnbind(intent) }
    override fun onDestroy() { inst = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    /** Visible text on the active screen, only requested by the user. */
    fun screenText(): String {
        val root = rootInActiveWindow ?: return ""
        val sb = StringBuilder()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || sb.length > 6000 || depth > 40) return
            if (n.isVisibleToUser) {
                val t = (n.text ?: n.contentDescription)?.toString()?.trim()
                if (!t.isNullOrEmpty()) sb.append(t).append('\n')
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        try { walk(root, 0) } catch (_: Exception) {}
        return sb.toString().take(6000)
    }

    fun global(command: String): Boolean {
        val action = when (command) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "power" -> GLOBAL_ACTION_POWER_DIALOG
            else -> return false
        }
        return try { performGlobalAction(action) } catch (_: Exception) { false }
    }

    private fun findNode(match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        fun walk(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            if (n.isVisibleToUser && match(n)) return n
            for (i in 0 until n.childCount) {
                val found = walk(n.getChild(i))
                if (found != null) return found
            }
            return null
        }
        return try { walk(root) } catch (_: Exception) { null }
    }

    fun clickText(label: String): Boolean {
        val q = label.trim().lowercase()
        if (q.isEmpty()) return false
        val node = findNode {
            val t = (it.text ?: it.contentDescription)?.toString()?.trim()?.lowercase().orEmpty()
            t == q || (t.length < 100 && t.contains(q))
        } ?: return false
        var current: AccessibilityNodeInfo? = node
        repeat(8) {
            val n = current ?: return@repeat
            if (n.isClickable && n.isEnabled) {
                if (n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            current = n.parent
        }
        return try { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Exception) { false }
    }

    fun typeText(value: String): Boolean {
        val node = findNode { it.isFocused && it.isEditable }
            ?: findNode { it.isEditable && it.isVisibleToUser }
            ?: return false
        return try {
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (_: Exception) { false }
    }

    fun scroll(down: Boolean): Boolean {
        val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val nodes = ArrayList<AccessibilityNodeInfo>()
        val root = rootInActiveWindow ?: return false
        fun collect(n: AccessibilityNodeInfo?) {
            if (n == null) return
            if (n.isVisibleToUser && n.isScrollable) nodes.add(n)
            for (i in 0 until n.childCount) collect(n.getChild(i))
        }
        return try {
            collect(root)
            nodes.asReversed().any { it.performAction(action) } || swipe(if (down) "up" else "down")
        } catch (_: Exception) { false }
    }

    /** Direction describes the finger movement. */
    fun swipe(direction: String): Boolean {
        if (Build.VERSION.SDK_INT < 24) return false
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat(); val h = dm.heightPixels.toFloat()
        val cx = w * .5f; val cy = h * .5f
        val (sx, sy, ex, ey) = when (direction) {
            "up" -> floatArrayOf(cx, h * .78f, cx, h * .25f)
            "down" -> floatArrayOf(cx, h * .25f, cx, h * .78f)
            "left" -> floatArrayOf(w * .82f, cy, w * .18f, cy)
            "right" -> floatArrayOf(w * .18f, cy, w * .82f, cy)
            else -> return false
        }
        return try {
            val path = Path().apply { moveTo(sx, sy); lineTo(ex, ey) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 350))
                .build()
            dispatchGesture(gesture, null, Handler(Looper.getMainLooper()))
        } catch (_: Exception) { false }
    }

    /** Screenshot (Android 11+). */
    fun shot(cb: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { cb(null); return }
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(r: ScreenshotResult) {
                    val hb = r.hardwareBuffer
                    val bmp = try { Bitmap.wrapHardwareBuffer(hb, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false) }
                    catch (_: Exception) { null }
                    try { hb.close() } catch (_: Exception) {}
                    cb(bmp)
                }
                override fun onFailure(errorCode: Int) { cb(null) }
            })
        } catch (_: Exception) { cb(null) }
    }
}
