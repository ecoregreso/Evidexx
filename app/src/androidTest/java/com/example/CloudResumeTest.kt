package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cloud.EvidenceCloudBackup
import com.example.cloud.awaitCloud
import com.example.crypto.Sha256Util
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Live SDK upload cancellation/resume; no production account or production evidence is used. */
@RunWith(AndroidJUnit4::class)
class CloudResumeTest {
    @Test fun cancelledWorkerRetainsSessionAndResumesImmutableObject() = runBlocking {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveCloudCapture") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val account = JSONObject(File(context.filesDir, "cloud-test.json").readText())
        val auth = EvidenceCloudBackup.auth(context)
        auth.signInWithEmailAndPassword(account.getString("email"), account.getString("password")).awaitCloud()
        val file = File(context.cacheDir, "resume-verification.wav")
        file.outputStream().use { output ->
            // Incompressible bytes exercise a long upload; this is deliberately not a sealed recording.
            val random = java.util.Random(19)
            repeat(256) { val bytes = ByteArray(65536); random.nextBytes(bytes); output.write(bytes) }
        }
        val hash = Sha256Util.hashFile(file)
        val key = "users/${auth.currentUser!!.uid}/evidence/${UUID.randomUUID()}/chunk_0_$hash.wav"
        val ref = FirebaseStorage.getInstance(EvidenceCloudBackup.firebase(context)).reference.child(key)
        val prefs = EvidenceCloudBackup.preferences(context)
        try {
            val first = launch(Dispatchers.IO) { EvidenceCloudBackup.put(context, file, key, "audio/wav", hash) }
            withTimeout(60000) {
                while (true) {
                    val task = ref.activeUploadTasks.firstOrNull()
                    if (prefs.getString("session:$key", null) != null && task != null && task.snapshot.bytesTransferred > 0 && !task.isComplete) break
                    check(first.isActive) { "Upload finished before cancellation could be exercised; rerun with network throttling." }
                    delay(10)
                }
            }
            first.cancelAndJoin()
            assertNotNull("Resumable URI survives cancellation", prefs.getString("session:$key", null))
            val result = withTimeout(240000) { EvidenceCloudBackup.put(context, file, key, "audio/wav", hash) }
            assertEquals(file.length(), result.sizeBytes)
            assertNull(prefs.getString("session:$key", null))
            val bytes = withTimeout(60000) { ref.getBytes(file.length() + 1).awaitCloud() }
            assertEquals("Server bytes match after resume", hash, Sha256Util.hashBytes(bytes))
            assertEquals(result.generation, EvidenceCloudBackup.put(context, file, key, "audio/wav", hash).generation)
            val proof = File(context.getExternalFilesDir(null), "live-verification/resume-result.txt")
            proof.parentFile!!.mkdirs()
            proof.writeText("Interrupted 16 MiB upload retained its resumable session; retry completed, downloaded SHA-256 matched and repeated upload reused the same object generation.\n")
        } finally { file.delete() }
    }
}
