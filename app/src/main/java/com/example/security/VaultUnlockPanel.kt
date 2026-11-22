package com.example.security

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import com.example.EviddexApplication
import com.example.stealth.StealthPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun VaultUnlockPanel(access: VaultAccess, changing: Boolean = false) {
    val context = LocalContext.current
    val prefs = remember { StealthPreferences(context) }
    var pin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var duress by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val session by access.session.collectAsState()
    val setup = !access.configured || changing || session == VaultSession.REAL && access.requiresPinUpgrade
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (setup) "Set your vault PIN" else "Evidence Vault is locked", style = MaterialTheme.typography.headlineSmall)
        Text(if (setup) "Use 6–12 digits. Keep your PIN safe. Your recordings remain on this device. An optional different duress PIN opens only the decoy vault." else "Unlock to view recordings, transcripts, reports and settings. Active recording continues while locked.")
        if (access.configured) OutlinedTextField(pin, { pin = it }, label = { Text(if (setup) "Current PIN" else "Vault PIN") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().testTag("vault_unlock_pin"))
        if (setup) {
            OutlinedTextField(newPin, { newPin = it }, label = { Text("New PIN") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().testTag("new_vault_pin"))
            OutlinedTextField(confirm, { confirm = it }, label = { Text("Confirm new PIN") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().testTag("confirm_vault_pin"))
            OutlinedTextField(duress, { duress = it }, label = { Text("Duress PIN (optional)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().testTag("new_duress_pin"))
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("vault_auth_error"))
        Button(onClick = {
            busy = true; error = ""
            val attempt=access.attemptEpoch()
            scope.launch {
                try {
                    withContext(Dispatchers.Default) {
                        if (setup) { require(newPin == confirm) { "New PINs do not match." }; access.setPins(pin, newPin, duress, attempt) }
                        else check(access.unlock(pin, attempt) != VaultSession.LOCKED) { if (access.retryAfterSeconds() > 0) "Try again in ${access.retryAfterSeconds()} seconds." else "Incorrect PIN" }
                    }
                    pin = ""; newPin = ""; confirm = ""; duress = ""
                    if (changing) error = "PIN updated."
                } catch (e: Exception) { error = e.message ?: "Could not unlock." }
                finally { busy = false }
            }
        }, enabled = !busy, modifier = Modifier.testTag("vault_unlock_confirm")) { Text(if (busy) "Checking…" else if (setup) "Save PIN" else "Unlock Vault") }
        if (!setup && prefs.isBiometricEnabled && context is FragmentActivity && !access.requiresPinUpgrade) {
            OutlinedButton(onClick = {
                if (access.retryAfterSeconds() > 0) { error = "Try again in ${access.retryAfterSeconds()} seconds."; return@OutlinedButton }
                val attempt=access.attemptEpoch()
                val prompt = BiometricPrompt(context, ContextCompat.getMainExecutor(context), object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { access.biometricUnlock(attempt) }
                    override fun onAuthenticationError(code: Int, message: CharSequence) { error = message.toString() }
                })
                prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Unlock EVIDDEX")
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).setNegativeButtonText("Use PIN").build())
            }) { Text("Unlock with biometrics") }
        }
    }
}
