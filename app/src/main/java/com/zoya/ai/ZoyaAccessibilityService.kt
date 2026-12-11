package com.zoya.ai

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Zoya phone-agent helper. It only acts while a WhatsApp send that the user
 * asked for is pending (short time window): it presses WhatsApp's Send
 * button once, then brings Zoya back so a multi-step command can continue.
 * It never reads or stores message content.
 */
class ZoyaAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "ZoyaAction"
        val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")

        @Volatile var instance: ZoyaAccessibilityService? = null
            private set
        @Volatile private var pendingSendUntil = 0L
        @Volatile private var sendCallback: ((Boolean, String) -> Unit)? = null

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val me = ComponentName(context, ZoyaAccessibilityService::class.java)
            return enabled.split(':').any {
                ComponentName.unflattenFromString(it) == me
            }
        }

        /** Arm a one-time WhatsApp Send press for [windowMs]. */
        fun armWhatsAppSend(windowMs: Long, callback: (Boolean, String) -> Unit) {
            sendCallback = callback
            pendingSendUntil = System.currentTimeMillis() + windowMs
        }

        fun cancelPendingSend(): ((Boolean, String) -> Unit)? {
            pendingSendUntil = 0L
            val cb = sendCallback
            sendCallback = null
            return cb
        }

        fun isSendPending(): Boolean = pendingSendUntil > System.currentTimeMillis()
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "Accessibility service connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() { }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isSendPending()) return
        val pkg = event?.packageName?.toString() ?: return
        if (pkg !in WHATSAPP_PACKAGES) return
        val root = rootInActiveWindow ?: return
        val sendNode = findSendButton(root, pkg) ?: return
        val clicked = clickNode(sendNode)
        if (!clicked) return
        Log.i(TAG, "WhatsApp Send pressed by accessibility service")
        val cb = cancelPendingSend()
        handler.postDelayed({
            bringZoyaToFront()
            cb?.invoke(true, "WhatsApp message bhej diya")
        }, 900)
    }

    private fun findSendButton(root: AccessibilityNodeInfo, pkg: String): AccessibilityNodeInfo? {
        val ids = listOf("$pkg:id/send", "$pkg:id/send_container")
        for (id in ids) {
            root.findAccessibilityNodeInfosByViewId(id)
                ?.firstOrNull { it.isVisibleToUser && it.isEnabled }
                ?.let { return it }
        }
        val labels = listOf("Send", "भेजें", "भेजा", "Enviar")
        for (label in labels) {
            root.findAccessibilityNodeInfosByText(label)
                ?.firstOrNull {
                    it.isVisibleToUser &&
                        it.contentDescription?.toString()?.equals(label, ignoreCase = true) == true
                }
                ?.let { return it }
        }
        return null
    }

    private fun clickNode(start: AccessibilityNodeInfo): Boolean {
        var node: AccessibilityNodeInfo? = start
        var depth = 0
        while (node != null && depth < 5) {
            if (node.isClickable) return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            node = node.parent
            depth++
        }
        return false
    }

    /** Accessibility services may start activities from the background. */
    fun bringZoyaToFront() {
        try {
            val intent = Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            startActivity(intent)
        } catch (e: Exception) {
            Log.e(TAG, "bringZoyaToFront failed: ${e.message}")
        }
    }

    fun bringZoyaToFrontAfter(delayMs: Long) {
        handler.postDelayed({ bringZoyaToFront() }, delayMs.coerceIn(0L, 60000L))
    }
}
