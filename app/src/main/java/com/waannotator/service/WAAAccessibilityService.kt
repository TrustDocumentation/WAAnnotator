package com.waannotator.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.waannotator.WAAApplication

/**
 * WAAAccessibilityService
 *
 * TRACE: Monitors WhatsApp Business accessibility events.
 *        When TYPE_WINDOW_STATE_CHANGED fires for WhatsApp (package = com.whatsapp.w4b
 *        or com.whatsapp), reads the conversation header title and broadcasts it to
 *        OverlayService via local broadcast.
 *
 * Chat title extraction strategy:
 *   WhatsApp's conversation header has a ViewGroup with the contact/group name as
 *   a child TextView. We walk the accessibility tree looking for a text node that
 *   matches: non-empty, not a phone number, not a timestamp, length < 100.
 *   The header region is typically the first sizeable text node in the window root
 *   whose contentDescription or text is not a status bar string.
 *
 * Preconditions:  User has granted Accessibility permission for this app.
 * Postconditions: On every WhatsApp screen change, OverlayService receives the
 *                 current chat name (or empty string if on the chat list / non-chat screen).
 */
class WAAAccessibilityService : AccessibilityService() {

    private var lastBroadcastName = ""

    // WhatsApp Business package name. Also include regular WhatsApp as fallback.
    companion object {
        private val WA_PACKAGES = setOf(
            "com.whatsapp.w4b",   // WhatsApp Business
            "com.whatsapp"        // Regular WhatsApp
        )

        // Known non-chat screen class names — when these appear, no chat is open
        private val NON_CHAT_CLASSES = setOf(
            "com.whatsapp.HomeActivity",
            "com.whatsapp.w4b.HomeActivity",
            "com.whatsapp.Main",
        )
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Config is set via xml/accessibility_service_config.xml
    }

    // TRACE: onAccessibilityEvent() → filters to WhatsApp window state changes →
    //        extracts chat title from accessibility tree → broadcasts to OverlayService.
    //        Edge cases:
    //          - Non-chat screens (chat list, settings) → broadcasts empty string
    //          - Group chats → group name extracted the same way
    //          - Calls screen → excluded (no matching text pattern)
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString() ?: return
        if (pkg !in WA_PACKAGES) return

        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return

        val root = rootInActiveWindow ?: return
        val chatName = extractChatName(root)
        root.recycle()

        if (chatName == lastBroadcastName) return
        lastBroadcastName = chatName

        // Broadcast to OverlayService
        val intent = Intent(WAAApplication.ACTION_CHAT_CHANGED).apply {
            `package` = packageName
            putExtra(WAAApplication.EXTRA_CHAT_NAME, chatName)
        }
        sendBroadcast(intent)
    }

    // TRACE: extractChatName() → walks accessibility tree to find the conversation header text.
    //        Strategy:
    //          1. Look for a node with resource-id matching WhatsApp's header title view IDs.
    //          2. Fall back to finding the first prominent text node that looks like a name.
    //        Returns empty string if we're not in a chat conversation screen.
    private fun extractChatName(root: AccessibilityNodeInfo): String {
        // Strategy 1: find by known resource-id patterns for WA header title
        val headerIds = listOf(
            "com.whatsapp:id/conversation_contact_name",
            "com.whatsapp.w4b:id/conversation_contact_name",
            "com.whatsapp:id/contact_name",
            "com.whatsapp.w4b:id/contact_name",
        )
        for (resId in headerIds) {
            val nodes = root.findAccessibilityNodeInfosByViewId(resId)
            if (nodes.isNotEmpty()) {
                val name = nodes[0].text?.toString()?.trim() ?: ""
                nodes.forEach { it.recycle() }
                if (name.isNotEmpty()) return name
            }
        }

        // Strategy 2: look for nodes with contentDescription that looks like a chat name
        // Walk tree, collect all text nodes, pick the most likely candidate
        val candidates = mutableListOf<String>()
        collectTextNodes(root, candidates, depth = 0, maxDepth = 6)

        // Filter: pick first text that is a plausible name (not a timestamp, not a status icon)
        return candidates.firstOrNull { text ->
            text.isNotEmpty() &&
            text.length in 2..80 &&
            !text.matches(Regex("\\d{1,2}:\\d{2}.*")) &&          // not a time
            !text.matches(Regex("\\+\\d[\\d\\s\\-()]{5,}")) &&    // not a phone number
            !text.matches(Regex("\\d+ (message|messages).*"))      // not message count
        } ?: ""
    }

    private fun collectTextNodes(
        node: AccessibilityNodeInfo?,
        out: MutableList<String>,
        depth: Int,
        maxDepth: Int
    ) {
        if (node == null || depth > maxDepth) return
        val text = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()
        if (!text.isNullOrEmpty()) out.add(text)
        else if (!desc.isNullOrEmpty()) out.add(desc)
        for (i in 0 until node.childCount) {
            collectTextNodes(node.getChild(i), out, depth + 1, maxDepth)
        }
    }

    override fun onInterrupt() {}
}
