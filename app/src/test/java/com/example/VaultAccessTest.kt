package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.security.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VaultAccessTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    @Before fun clean() { context.getSharedPreferences("eviddex_stealth_prefs",0).edit().clear().commit() }
    @Test fun coldLaunchLockedAndNoUniversalDefaultPins() {
        val a = VaultAccess(context)
        assertFalse(a.configured); assertEquals(VaultSession.LOCKED, a.unlock("1234"))
        a.setPins("", "654321", "987654"); a.lock()
        assertEquals(VaultSession.DECOY,a.unlock("987654")); a.lock()
        assertEquals(VaultSession.REAL,a.unlock("654321"))
        assertEquals(VaultSession.LOCKED,VaultAccess(context).session.value)
        assertFalse(context.getSharedPreferences("eviddex_stealth_prefs",0).all.values.any { it == "654321" || it == "987654" })
    }
    @Test fun pinChangeRequiresRealSessionAndCurrentPin() {
        val a=VaultAccess(context);a.setPins("","654321");a.lock()
        assertThrows(IllegalStateException::class.java) { a.setPins("654321","456789") }
        a.unlock("654321")
        assertThrows(IllegalStateException::class.java) { a.setPins("111111","456789") }
        a.setPins("654321","456789");a.lock()
        assertEquals(VaultSession.LOCKED,a.unlock("654321"));assertEquals(VaultSession.REAL,a.unlock("456789"))
    }
    @Test fun lockoutSurvivesNewAccessInstance() {
        val a=VaultAccess(context);a.setPins("","654321");a.lock()
        repeat(5) { assertEquals(VaultSession.LOCKED,a.unlock("000000")) }
        val restarted=VaultAccess(context)
        assertTrue(restarted.retryAfterSeconds()>0);assertEquals(VaultSession.LOCKED,restarted.unlock("654321"))
    }
    @Test fun legacyPinMigratesWithoutPlaintextAndRequiresRotation() {
        val prefs=context.getSharedPreferences("eviddex_stealth_prefs",0)
        prefs.edit().putString("vault_pin","2468").putString("duress_pin","1357").commit()
        val a=VaultAccess(context)
        assertFalse(prefs.contains("vault_pin"));assertFalse(prefs.contains("duress_pin"))
        assertEquals(VaultSession.REAL,a.unlock("2468"));assertTrue(a.requiresPinUpgrade)
        assertThrows(IllegalStateException::class.java) { a.requireReal() }
        a.setPins("2468","456789");a.requireReal()
    }
    @Test fun backgroundLockInvalidatesPendingPinAndBiometricAttempts() {
        val a=VaultAccess(context);a.setPins("","654321")
        val pending=a.attemptEpoch();a.lock()
        assertEquals(VaultSession.LOCKED,a.unlock("654321",pending))
        a.biometricUnlock(pending);assertEquals(VaultSession.LOCKED,a.session.value)
        assertThrows(IllegalStateException::class.java) { a.setPins("654321","345678",attempt=pending) }
    }
    @Test fun invalidOrEqualNewPinsAreRejected() {
        val a=VaultAccess(context)
        assertThrows(IllegalArgumentException::class.java) { a.setPins("","1234") }
        assertThrows(IllegalArgumentException::class.java) { a.setPins("","654321","654321") }
        assertThrows(IllegalArgumentException::class.java) { a.setPins("","abcdef") }
        assertFalse(a.configured)
    }
}
