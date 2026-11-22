package com.example.cloud

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.ClearCredentialStateRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.launch

@Composable
fun observeCloudAccount(): State<FirebaseUser?> {
    val context = LocalContext.current
    val auth = remember { EvidenceCloudBackup.auth(context) }
    val account = remember { mutableStateOf(auth.currentUser) }
    DisposableEffect(auth) {
        val listener = com.google.firebase.auth.FirebaseAuth.AuthStateListener { account.value = it.currentUser }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }
    return account
}

@Composable
fun CloudAccountPanel() {
    val context = LocalContext.current
    val auth = remember { EvidenceCloudBackup.auth(context) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var account by remember { mutableStateOf(auth.currentUser?.email) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    DisposableEffect(auth) {
        val listener = com.google.firebase.auth.FirebaseAuth.AuthStateListener { account = it.currentUser?.email }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Cloud evidence backup", style = MaterialTheme.typography.titleMedium)
        Text("Completed media segments and transcript updates save to cloud during recording. Stop finishes the transcript and adds the final integrity seal. Offline changes wait for a connection.", style = MaterialTheme.typography.bodySmall)
        if (account == null) {
            OutlinedTextField(email, { email = it }, label = { Text("Desktop account email") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("cloud_email"))
            OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().testTag("cloud_password"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                fun signIn(create: Boolean) {
                    busy = true; message = "Connecting…"
                    scope.launch {
                        try {
                            if (create) auth.createUserWithEmailAndPassword(email.trim(), password).awaitCloud()
                            else auth.signInWithEmailAndPassword(email.trim(), password).awaitCloud()
                            password = ""; EvidenceCloudBackup.retryPending(context)
                            message = "Signed in. Evidence backups queued."
                        } catch (e: Exception) { message = e.message ?: "Could not sign in." }
                        finally { busy = false }
                    }
                }
                Button({ signIn(false) }, enabled = !busy && email.isNotBlank() && password.isNotBlank(), modifier = Modifier.testTag("cloud_sign_in")) { Text("Sign in") }
                OutlinedButton({ signIn(true) }, enabled = !busy && email.isNotBlank() && password.length >= 6) { Text("Create account") }
            }
            OutlinedButton(onClick = {
                busy = true; message = "Choose your Google account…"
                scope.launch {
                    try {
                        val option = GetSignInWithGoogleOption.Builder(EvidenceCloudBackup.config(context).getString("oAuthClientId")).build()
                        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                            val result = CredentialManager.create(context).getCredential(context, GetCredentialRequest.Builder().addCredentialOption(option).build())
                            val token = GoogleIdTokenCredential.createFrom(result.credential.data)
                            auth.signInWithCredential(GoogleAuthProvider.getCredential(token.idToken, null)).awaitCloud()
                        }
                        EvidenceCloudBackup.retryPending(context); message = "Signed in. Pending evidence queued."
                    } catch (e: Exception) { message = e.message ?: "Google sign-in did not complete." }
                    finally { busy = false }
                }
            }, enabled = !busy, modifier = Modifier.testTag("cloud_google_sign_in")) { Text("Sign in with Google") }
            TextButton(onClick = { scope.launch {
                try { auth.sendPasswordResetEmail(email.trim()).awaitCloud(); message = "Check your email for password recovery." }
                catch (e: Exception) { message = e.message ?: "Password recovery did not complete." }
            } }, enabled = email.isNotBlank() && !busy) { Text("Reset password") }
            Text("Use the same Firebase account as desktop to access your evidence on both devices.", style = MaterialTheme.typography.bodySmall)
        } else {
            var cloudChoices by remember(account) { mutableStateOf<List<CloudVaultRestore.CloudChoice>>(emptyList()) }
            var selected by remember(account) { mutableStateOf<Set<String>>(emptySet()) }
            Text("Signed in: $account")
            OutlinedButton(onClick={busy=true;scope.launch { try { cloudChoices=CloudVaultRestore.choices(context);message="Choose cloud snapshots to import." } catch(e:Exception) { message=e.message.orEmpty() } finally { busy=false } }},enabled=!busy,modifier=Modifier.testTag("list_cloud_imports")) { Text("Choose records to import") }
            cloudChoices.forEach { choice -> Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                androidx.compose.material3.Checkbox(checked=choice.id in selected,onCheckedChange={checked->selected=if(checked)selected+choice.id else selected-choice.id})
                Text("${choice.title} · ${choice.state}",modifier=Modifier.weight(1f))
            } }
            if(cloudChoices.isNotEmpty())Button(onClick={val selection=selected;busy=true;scope.launch { try { message="Imported ${CloudVaultRestore.restore(context,selection)} selected snapshots. Existing evidence retained." } catch(e:Exception) { message=e.message.orEmpty() } finally { busy=false } }},enabled=!busy && selected.isNotEmpty(),modifier=Modifier.testTag("import_selected_cloud_records")) { Text("Import selected records") }

            OutlinedButton(onClick={ busy=true;scope.launch {
                try { message="Imported ${CloudVaultRestore.restore(context)} new snapshots; existing recordings and seals are unchanged." }
                catch(e:Exception) { message=e.message ?: "Restore failed; existing recordings retained." }
                finally { busy=false }
            } },enabled=!busy,modifier=Modifier.testTag("cloud_restore")) { Text("Import cloud snapshots alongside this vault") }
            Text("Imports preserve each original manifest, media and seal in a separate read-only history. Unfinished records can be imported too; they have no final seal. Existing local recordings are never replaced. Cloud copies are readable by the cloud provider and authorized account; they are not end-to-end encrypted.",style=MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ scope.launch { EvidenceCloudBackup.retryPending(context); message = "Backups queued. Check each record in the Vault." } }) { Text("Retry backups") }
                TextButton({ auth.signOut(); scope.launch { try { CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest()) } catch (_: Exception) {} }; message = "Signed out. Local evidence remains saved." }) { Text("Sign out") }
            }
        }
        if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("cloud_account_message"))
    }
}

@Composable
fun CloudEvidenceStatus(id: String) {
    val context = LocalContext.current
    val prefs = remember { EvidenceCloudBackup.preferences(context) }
    var message by remember(id) { mutableStateOf(prefs.getString("message:$id", null) ?: "Cloud saving has not started") }
    DisposableEffect(id, prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "message:$id") message = prefs.getString(key, null) ?: "Cloud saving pending"
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("cloud_backup_status"))
        TextButton({ EvidenceCloudBackup.enqueue(context, id, true) }) { Text("Retry cloud backup") }
    }
}
