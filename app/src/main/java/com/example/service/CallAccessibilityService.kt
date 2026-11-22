package com.example.service

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.telecom.TelecomManager
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Optional, ephemeral dialer hints. Never starts capture or changes stored evidence. */
data class ActiveCallState(val suggestedLabel: String = "", val suggestedDirection: String = "UNKNOWN")

class CallAccessibilityService : AccessibilityService() {
    companion object {
        private val mutableHints = MutableStateFlow<ActiveCallState?>(null)
        val callState = mutableHints.asStateFlow()
        private val mutableEnabled = MutableStateFlow(false)
        val enabled = mutableEnabled.asStateFlow()
    }
    private val handler = Handler(Looper.getMainLooper())
    private val expire = Runnable { mutableHints.value = null }
    override fun onServiceConnected() { mutableEnabled.value = true }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val defaultDialer = getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        val hint = CallContextHints.parse(event.packageName?.toString(), event.text.map { it.toString() }, defaultDialer)
        if (hint != null || CallContextHints.isDialer(event.packageName?.toString(), defaultDialer)) {
            handler.removeCallbacks(expire)
            mutableHints.value = hint
            if (hint != null) handler.postDelayed(expire, 45_000)
        }
    }
    private fun clear() { handler.removeCallbacks(expire); mutableHints.value = null }
    override fun onInterrupt() { clear() }
    override fun onDestroy() { clear(); mutableEnabled.value = false; super.onDestroy() }
}

internal object CallContextHints {
    private val dialers = setOf("com.android.dialer", "com.google.android.dialer", "com.samsung.android.dialer", "com.android.incallui", "com.android.server.telecom")
    fun isDialer(pkg: String?, defaultDialer: String?) = pkg != null && (pkg in dialers || pkg == defaultDialer)
    fun parse(pkg: String?, text: List<String>, defaultDialer: String? = null): ActiveCallState? {
        if (!isDialer(pkg, defaultDialer)) return null
        val joined = text.joinToString(" ").take(2000).lowercase()
        if (Regex("\\b(ended|disconnected|missed|declined)\\b").containsMatchIn(joined)) return null
        val direction = when {
            Regex("\\bincoming\\b").containsMatchIn(joined) -> "INCOMING"
            Regex("\\b(dialing|calling|outgoing)\\b").containsMatchIn(joined) -> "OUTGOING"
            Regex("\\bconnected\\b").containsMatchIn(joined) -> "UNKNOWN"
            else -> return null
        }
        return ActiveCallState(text.firstOrNull()?.take(160).orEmpty(), direction)
    }
}
