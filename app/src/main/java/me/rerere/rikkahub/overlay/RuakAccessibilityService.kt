package me.rerere.rikkahub.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import me.rerere.rikkahub.data.datastore.AgentV2Config
import java.lang.ref.WeakReference

/**
 * Screen reading and actions for the device_get_screen / device_action tools.
 * Holds no screen history: nodes are captured on demand and dropped after the call.
 */
class RuakAccessibilityService : AccessibilityService() {
    private var nodes: List<AccessibilityNodeInfo> = emptyList()
    private var fallbackOverlay: OverlayController? = null

    override fun onServiceConnected() {
        instance = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        fallbackOverlay?.hide()
        instance = null
        super.onDestroy()
    }

    /** Bubble without SYSTEM_ALERT_WINDOW, for builds that block it on low-RAM devices. */
    fun showBubble(onHidden: () -> Unit = {}) {
        val overlay = fallbackOverlay
            ?: OverlayController(this, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, onHidden)
                .also { fallbackOverlay = it }
        overlay.show()
    }

    fun hideBubble() {
        fallbackOverlay?.hide()
    }

    /** "[3] button 'Send'" lines. Password fields and blocked packages are never exported. */
    fun describeScreen(maxNodes: Int = 80): String {
        val root = rootInActiveWindow ?: return "ERROR: no readable window"
        val pkg = root.packageName?.toString().orEmpty()
        if (isSensitive(pkg)) return "ERROR: screen reading is disabled for $pkg"
        val found = ArrayList<AccessibilityNodeInfo>()
        val out = StringBuilder("app=$pkg\n")
        val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        var visited = 0
        while (queue.isNotEmpty() && found.size < maxNodes && visited < 1500) {
            val node = queue.removeFirst()
            visited++
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
            if (!node.isVisibleToUser || node.isPassword) continue
            val label = (node.text ?: node.contentDescription)?.toString()?.replace('\n', ' ')?.take(120)
            if (label.isNullOrBlank() && !node.isClickable && !node.isEditable) continue
            val kind = when {
                node.isEditable -> "input"
                node.isClickable -> "button"
                node.isScrollable -> "scroll"
                else -> "text"
            }
            out.append('[').append(found.size).append("] ").append(kind).append(" '").append(label.orEmpty()).append("'\n")
            found += node
        }
        nodes = found
        return out.toString().take(5000)
    }

    fun perform(action: String, nodeId: Int?, packageName: String?, text: String?): String {
        val current = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (action in listOf("tap", "set_text", "scroll_up", "scroll_down") && isSensitive(current)) {
            return "ERROR: actions are disabled for $current"
        }
        val ok = when (action) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "lock" -> Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            "launch_app" -> launch(packageName)
            "tap" -> node(nodeId)?.let { target ->
                var n: AccessibilityNodeInfo? = target
                while (n != null && !n.isClickable) n = n.parent
                n?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } == true
            "set_text" -> node(nodeId)?.performAction(
                AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text.orEmpty())
                },
            ) == true
            "scroll_down" -> scroll(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            "scroll_up" -> scroll(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            else -> return "ERROR: unknown action $action"
        }
        return if (ok) "OK: $action" else "ERROR: $action failed; call device_get_screen again"
    }

    private fun node(id: Int?) =
        id?.let { nodes.getOrNull(it) }?.takeIf { it.refresh() && it.isVisibleToUser && !it.isPassword }

    private fun scroll(action: Int): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        rootInActiveWindow?.let { queue.add(it) }
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 1500) {
            val n = queue.removeFirst()
            if (n.isScrollable && n.isVisibleToUser) return n.performAction(action)
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return false
    }

    private fun launch(pkg: String?): Boolean {
        val intent = pkg?.let { packageManager.getLaunchIntentForPackage(it) } ?: return false
        return runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    private fun isSensitive(pkg: String): Boolean {
        val keywords = sensitivePackagesProvider()
        return keywords.any { it.isNotBlank() && pkg.contains(it.trim(), ignoreCase = true) }
    }

    companion object {
        private var instance: WeakReference<RuakAccessibilityService>? = null
        fun get(): RuakAccessibilityService? = instance?.get()

        /** Wired in RikkaHubApp to read Settings.agentV2Config.sensitivePackages. */
        @Volatile
        var sensitivePackagesProvider: () -> List<String> = { AgentV2Config.DEFAULT_SENSITIVE_PACKAGES }
    }
}
