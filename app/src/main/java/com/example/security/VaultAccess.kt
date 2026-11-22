package com.example.security

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

enum class VaultSession { LOCKED, REAL, DECOY }

/** One process-wide access decision; never restored from an Activity saved-state bundle. */
class VaultAccess(context: Context) {
    private val prefs = context.getSharedPreferences("eviddex_stealth_prefs", Context.MODE_PRIVATE)
    private val sessionGuard = Any()
    private val epoch = java.util.concurrent.atomic.AtomicLong(0)
    fun attemptEpoch(): Long = epoch.get()
    private val state = MutableStateFlow(VaultSession.LOCKED)
    val session = state.asStateFlow()
    val configured get() = prefs.contains("pin_verifier")
    val requiresPinUpgrade get() = prefs.getBoolean("pin_upgrade", false)
    init {
        // Preserve a deliberately configured legacy credential without retaining its plaintext.
        if (!configured && prefs.contains("vault_pin")) {
            val pin = prefs.getString("vault_pin", "")!!
            val duress = prefs.getString("duress_pin", null)
            prefs.edit().putString("pin_verifier", encode(pin))
                .putString("duress_verifier", duress?.takeIf { it != pin }?.let(::encode))
                .putBoolean("pin_upgrade", true).remove("vault_pin").remove("duress_pin").commit()
        } else prefs.edit().remove("vault_pin").remove("duress_pin").commit()
    }
    fun lock() { synchronized(sessionGuard) { epoch.incrementAndGet(); state.value = VaultSession.LOCKED } }
    fun requireReal() { check(state.value == VaultSession.REAL && !requiresPinUpgrade) { "Unlock the vault first." } }
    fun retryAfterSeconds(): Long {
        val wall = prefs.getLong("pin_retry_wall", 0) - System.currentTimeMillis()
        val sameBoot = prefs.getInt("pin_boot", -1) == bootCount()
        val elapsed = if (sameBoot) prefs.getLong("pin_retry_elapsed", 0) - SystemClock.elapsedRealtime() else 0
        return ((maxOf(wall, elapsed, 0) + 999) / 1000).coerceAtMost(3600)
    }
    private val appContext = context.applicationContext
    private fun bootCount() = android.provider.Settings.Global.getInt(appContext.contentResolver, "boot_count", 0)
    @Synchronized fun unlock(pin: String, attempt: Long = epoch.get()): VaultSession {
        if (attempt != epoch.get() || !configured || retryAfterSeconds() > 0) return VaultSession.LOCKED
        val result = when {
            matches(pin, prefs.getString("pin_verifier", null)) -> VaultSession.REAL
            matches(pin, prefs.getString("duress_verifier", null)) -> VaultSession.DECOY
            else -> VaultSession.LOCKED
        }
        if (result == VaultSession.LOCKED) {
            val failures = prefs.getInt("pin_failures", 0) + 1
            val delay = if (failures < 5) 0L else (30L shl (failures - 5).coerceAtMost(7)).coerceAtMost(3600) * 1000
            prefs.edit().putInt("pin_failures", failures).putInt("pin_boot", bootCount())
                .putLong("pin_retry_wall", System.currentTimeMillis() + delay)
                .putLong("pin_retry_elapsed", SystemClock.elapsedRealtime() + delay).commit()
        } else {
            prefs.edit().remove("pin_failures").remove("pin_retry_wall").remove("pin_retry_elapsed").commit()
            synchronized(sessionGuard) {
                if (attempt != epoch.get()) return VaultSession.LOCKED
                state.value = result
            }
        }
        return result
    }
    @Synchronized fun setPins(current: String, pin: String, duress: String = "", attempt: Long = epoch.get()) {
        check(attempt == epoch.get()) { "Session changed; unlock again." }
        require(pin.matches(Regex("[0-9]{6,12}"))) { "Choose a PIN with 6–12 digits." }
        require(duress.isEmpty() || duress.matches(Regex("[0-9]{6,12}")) && duress != pin) { "Duress PIN must be different and have 6–12 digits." }
        if (configured) {
            check(state.value == VaultSession.REAL) { "Unlock the real vault first." }
            check(retryAfterSeconds() == 0L && unlock(current, attempt) == VaultSession.REAL) { "Current PIN is incorrect or temporarily locked." }
        }
        check(prefs.edit().putString("pin_verifier", encode(pin))
            .putString("duress_verifier", duress.takeIf { it.isNotEmpty() }?.let(::encode))
            .putBoolean("pin_upgrade", false).remove("vault_pin").remove("duress_pin").commit())
        synchronized(sessionGuard) { if (attempt == epoch.get()) state.value = VaultSession.REAL }
    }
    fun biometricUnlock(attempt: Long) { synchronized(sessionGuard) { if(attempt == epoch.get() && configured && !requiresPinUpgrade && retryAfterSeconds()==0L) state.value = VaultSession.REAL } }
    companion object {
        // PBKDF2-HMAC-SHA1 is available on every supported API (24+). Salted, slow PIN verifier.
        private const val ITERATIONS = 210_000
        private fun encode(pin: String): String {
            val salt = ByteArray(32).also { SecureRandom().nextBytes(it) }
            return "$ITERATIONS:${Base64.encodeToString(salt, Base64.NO_WRAP)}:${Base64.encodeToString(derive(pin, salt, ITERATIONS), Base64.NO_WRAP)}"
        }
        private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
            val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
            return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded } finally { spec.clearPassword() }
        }
        private fun matches(pin: String, encoded: String?): Boolean = try {
            if (encoded == null || pin.length > 128) false else {
                val parts = encoded.split(':'); val rounds = parts[0].toInt()
                require(rounds in 100_000..1_000_000)
                MessageDigest.isEqual(derive(pin, Base64.decode(parts[1], Base64.NO_WRAP), rounds), Base64.decode(parts[2], Base64.NO_WRAP))
            }
        } catch (_: Exception) { false }
    }
}
