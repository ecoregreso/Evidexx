package com.example

import com.example.service.CallContextHints
import org.junit.Assert.*
import org.junit.Test

class CallContextHintsTest {
    @Test fun unrelatedAppsAndGenericCallTextDoNotCreateCallerHints() {
        assertNull(CallContextHints.parse("example.phone.notes", listOf("Incoming call", "Alice")))
        assertNull(CallContextHints.parse("com.android.dialer", listOf("Call history")))
        assertNull(CallContextHints.parse("com.android.dialer", listOf("Missed incoming call")))
        assertNull(CallContextHints.parse("com.android.dialer", listOf("Call disconnected")))
    }
    @Test fun recognizedDialersOfferBoundedSuggestionsWithoutClaimingIdentity() {
        val incoming = CallContextHints.parse("com.android.dialer", listOf("Unverified label", "Incoming call"))!!
        assertEquals("INCOMING", incoming.suggestedDirection)
        assertEquals("Unverified label", incoming.suggestedLabel)
        assertEquals("OUTGOING", CallContextHints.parse("my.default.dialer", listOf("Dialing"), "my.default.dialer")!!.suggestedDirection)
        assertEquals("UNKNOWN", CallContextHints.parse("com.android.dialer", listOf("Connected"))!!.suggestedDirection)
        assertEquals(160, CallContextHints.parse("com.android.dialer", listOf("x".repeat(200), "Incoming call"))!!.suggestedLabel.length)
    }
}
