package com.example.cloud

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import androidx.work.*
import com.example.EviddexApplication
import com.example.crypto.*
import com.example.data.local.EvidenceDatabase
import com.example.export.EvidencePackageExporter
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.storage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal suspend fun <T> Task<T>.awaitCloud(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
    addOnFailureListener { if (continuation.isActive) continuation.resumeWithException(it) }
    addOnCanceledListener { continuation.cancel() }
}
class BackupBlocked(message: String) : IllegalStateException(message)

object EvidenceCloudBackup {
    private const val APP = "EvidenceBackup"
    fun preferences(context: Context) = context.getSharedPreferences("evidence_cloud", Context.MODE_PRIVATE)
    @Synchronized fun firebase(context: Context): FirebaseApp {
        FirebaseApp.getApps(context).firstOrNull { it.name == APP }?.let { return it }
        val config = config(context)
        return FirebaseApp.initializeApp(context, FirebaseOptions.Builder().setApiKey(config.getString("apiKey"))
            .setApplicationId(config.getString("appId")).setProjectId(config.getString("projectId"))
            .setStorageBucket(config.getString("storageBucket")).build(), APP)
    }
    fun config(context: Context) = JSONObject(context.assets.open("cloud/firebase-config.json").bufferedReader().use { it.readText() })
    fun auth(context: Context) = FirebaseAuth.getInstance(firebase(context))
    fun name(id: String) = "evidence-cloud-$id"
    fun status(context: Context, id: String, phase: String, message: String) {
        preferences(context).edit().putString("phase:$id", phase).putString("message:$id", message).apply()
    }
    @Synchronized fun enqueue(context: Context, id: String, replace: Boolean = false) {
        val prefs = preferences(context)
        val revision = prefs.getLong("revision:$id", 0) + 1
        prefs.edit().putLong("revision:$id", revision).commit()
        val user = auth(context).currentUser
        if (user == null || user.isAnonymous) { status(context, id, "sign_in", "Saved on device. Sign in to enable cloud saving."); return }
        val owner = prefs.getString("owner:$id", null)
        if (owner != null && owner != user.uid) { status(context, id, "account", "Sign in to the original cloud account for this evidence."); return }
        if (owner == null) prefs.edit().putString("owner:$id", user.uid).commit()
        val request = OneTimeWorkRequestBuilder<EvidenceBackupWorker>()
            .setInputData(workDataOf("incidentId" to id)).addTag("evidence-cloud")
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        // Append guarantees a change racing the running worker's completion cannot be lost.
        // Queued workers coalesce by comparing the durable local/remote revision receipts.
        WorkManager.getInstance(context).enqueueUniqueWork(name(id), ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        if (prefs.getString("phase:$id", "") !in listOf("uploading", "saved")) status(context, id, "queued", "Cloud saving queued; device copy is saved.")
    }
    suspend fun retryPending(context: Context) {
        val dao = EvidenceDatabase.getInstance(context).evidenceDao()
        val prefs = preferences(context); val uid = auth(context).currentUser?.uid ?: return
        for (incident in dao.getIncidentsSnapshot()) {
            val owner = prefs.getString("owner:${incident.id}", null)
            if (owner != null && owner != uid) continue
            val block = dao.getBlockForIncident(incident.id)
            if (block != null && prefs.getString("sealed:${incident.id}", null) == block.blockHash && prefs.getString("phase:${incident.id}", null) == "complete") continue
            enqueue(context, incident.id)
        }
    }

    /** Upload one immutable object, preserving the SDK resumable session across worker/process restarts. */
    internal suspend fun put(context: Context, file: File, key: String, type: String, hash: String): StorageMetadata =
        com.example.security.EvidenceFiles.withUploadFile(file, File(context.cacheDir, "upload_plain")) { plain -> putPlain(context, plain, key, type, hash) }

    private suspend fun putPlain(context: Context, file: File, key: String, type: String, hash: String): StorageMetadata {
        val prefs = preferences(context)
        val sessionKey = "session:$key"
        val reference = FirebaseStorage.getInstance(firebase(context)).apply { maxUploadRetryTimeMillis = 60000 }.reference.child(key)
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input -> val buffer = ByteArray(65536); while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) } }
        val md5 = android.util.Base64.encodeToString(digest.digest(), android.util.Base64.NO_WRAP)
        val existing = try { reference.metadata.awaitCloud() } catch (e: StorageException) { if (e.errorCode == StorageException.ERROR_OBJECT_NOT_FOUND) null else throw e }
        val metadata = existing ?: run {
            val headers = StorageMetadata.Builder().setContentType(type).setCustomMetadata("sha256", hash).build()
            val session = prefs.getString(sessionKey, null)?.let(Uri::parse)
            val task = reference.putFile(Uri.fromFile(file), headers, session)
            task.addOnProgressListener { snapshot -> snapshot.uploadSessionUri?.let { prefs.edit().putString(sessionKey, it.toString()).commit() } }
            try { task.awaitCloud().metadata ?: error("Cloud upload returned no receipt.") }
            catch (e: StorageException) {
                if (e.httpResultCode in listOf(404, 410) || e.errorCode == StorageException.ERROR_INVALID_CHECKSUM) prefs.edit().remove(sessionKey).commit()
                throw e
            } finally {
                // Pausing retains the server-side session; cancellation would discard progress.
                if (!task.isComplete) task.pause()
            }
        }
        if (metadata.sizeBytes != file.length() || metadata.md5Hash != md5 || metadata.getCustomMetadata("sha256") != hash) throw BackupBlocked("Cloud bytes do not match this evidence. Backup stopped.")
        prefs.edit().remove(sessionKey).apply()
        return metadata
    }

    suspend fun upload(context: Context, id: String, progress: suspend (String) -> Unit = {}) {
        withContext(Dispatchers.IO) {
            val user = auth(context).currentUser ?: throw BackupBlocked("Sign in to enable cloud saving. Device evidence is saved.")
            if (user.isAnonymous) throw BackupBlocked("Use a permanent cloud account.")
            val prefs = preferences(context)
            val owner = prefs.getString("owner:$id", null)
            if (owner != null && owner != user.uid) throw BackupBlocked("Sign in to this evidence's original cloud account.")
            prefs.edit().putString("owner:$id", user.uid).commit()
            val revision = prefs.getLong("revision:$id", 0)
            val db = EvidenceDatabase.getInstance(context); val dao = db.evidenceDao()
            val snapshot = db.withTransaction {
                val incident = dao.getIncidentById(id) ?: throw BackupBlocked("Local evidence is missing.")
                val block = dao.getBlockForIncident(id)
                if (incident.isSealed && (block == null || LedgerVerifier(dao).verifyIncident(block) !is IntegrityResult.Valid)) throw BackupBlocked("Integrity verification failed; cloud upload blocked.")
                Triple(incident, dao.getChunksForIncident(id), Pair(dao.getBookmarksForIncident(id), block))
            }
            val (incident, chunks, rest) = snapshot; val (bookmarks, block) = rest
            val base = "users/${user.uid}/evidence/$id/"
            suspend fun report(message: String) { status(context, id, "uploading", message); progress(message) }
            var previous = incident.genesisHash
            for ((index, chunk) in chunks.withIndex()) {
                val file = File(chunk.filePath)
                if (chunk.chunkIndex != index || !file.isFile || com.example.security.EvidenceFiles.length(file) != chunk.byteLength || chunk.prevChainHash != previous || Sha256Util.computeChainedHash(previous, index, chunk.byteLength, chunk.chunkContentHash) != chunk.chainedHash) throw BackupBlocked("Media integrity failed; cloud saving stopped.")
                previous = chunk.chainedHash
                report("Saving recorded segment ${index + 1} of ${chunks.size}")
                val extension = if (incident.mediaType == "VIDEO") "mp4" else "wav"
                val key = base + "chunk_${index}_${chunk.chunkContentHash}.$extension"
                val receipt = "object-receipt:$key"
                // Acknowledged immutable cloud bytes do not need decrypt/hash/MD5/upload again on each revision.
                // The complete local evidence is still verified before publishing a final seal.
                if (prefs.getLong(receipt, -1) != chunk.byteLength) {
                    if (Sha256Util.hashFile(file) != chunk.chunkContentHash) throw BackupBlocked("Media integrity failed; cloud saving stopped.")
                    put(context, file, key, if (extension == "mp4") "video/mp4" else "audio/wav", chunk.chunkContentHash)
                    prefs.edit().putLong(receipt, chunk.byteLength).commit()
                }
            }
            com.example.recorder.RecoveryArtifacts.entries(incident.transcript).forEach { row ->
                val original = File(context.filesDir,"vault/$id/${row.getString("sourceFile")}")
                val hash = row.getString("sourceHash")
                check(com.example.security.EvidenceFiles.length(original)==row.getLong("sourceBytes") && Sha256Util.hashFile(original)==hash) { "Recovery original changed; cloud save blocked." }
                report("Saving retained original PCM and recovery provenance")
                put(context,original,base+"chunk_${row.getString("sourceFile").removePrefix("audio_chunk_").removeSuffix(".wav")}_$hash.wav","audio/wav",hash)
            }
            val spool = File(context.filesDir, "cloud_spool/$id").apply { mkdirs() }
            val exporter = EvidencePackageExporter(context)
            val manifest = exporter.manifest(incident, chunks, bookmarks, block, incident.isSealed)
            // Closed but unsupported incomplete files still get byte-preserving cloud retention.
            // They remain explicitly unsealed, independent of derivative provenance.
            val captureStatus=(context.applicationContext as EviddexApplication).recorderEngine.status.value
            val retained=org.json.JSONArray()
            if(!incident.isSealed && !(captureStatus.incidentId==id && (captureStatus.isRecording || captureStatus.isFinalizing || captureStatus.shutdownUnresolved))) {
                val linked=com.example.recorder.RecoveryArtifacts.entries(incident.transcript).map { it.getString("sourceFile") }.toSet()
                File(context.filesDir,"vault/$id").listFiles().orEmpty().filter { file ->
                    file.isFile && file.name.matches(Regex("(audio_chunk_[0-9]+\\.wav|video_[0-9]+\\.mp4)")) && file.name !in linked && chunks.none { File(it.filePath).canonicalPath==file.canonicalPath }
                }.forEachIndexed { index,file ->
                    val hash=Sha256Util.hashFile(file);val length=com.example.security.EvidenceFiles.length(file)
                    val extension=if(file.name.endsWith(".mp4"))"mp4" else "wav"
                    val storageFile="chunk_${1000000+index}_${hash}.$extension"
                    report("Saving incomplete original; final seal is unavailable")
                    put(context,file,base+storageFile,if(extension=="mp4")"video/mp4" else "audio/wav",hash)
                    retained.put(org.json.JSONObject().put("sourceFile",file.name).put("sourceHash",hash).put("sourceBytes",length).put("storageFile",storageFile))
                }
            }
            manifest.put("retainedRawFiles",retained)
            val bytes = manifest.toString(2).toByteArray(Charsets.UTF_8)
            val manifestHash = Sha256Util.hashBytes(bytes)
            val manifestFile = File(spool, "$manifestHash.json")
            if (!manifestFile.exists() || Sha256Util.hashFile(manifestFile) != manifestHash) {
                val temporary = File(spool, "$manifestHash.partial")
                temporary.outputStream().use { it.write(bytes); it.fd.sync() }
                com.example.security.EvidenceFiles.protect(temporary)
                check(temporary.renameTo(manifestFile))
            }
            val manifestKey = base + "manifest_$manifestHash.json"
            report("Saving detailed evidence and transcript")
            put(context, manifestFile, manifestKey, "application/json", manifestHash)
            var packageKey = ""; var packageHash = ""
            if (incident.isSealed && block != null) {
                val archive = File(spool, "${block.blockHash}.zip")
                val archiveReceipt = "spool-sha:${block.blockHash}"
                if (archive.isFile && prefs.getString(archiveReceipt, null) != Sha256Util.hashFile(archive)) archive.delete()
                if (!archive.isFile) {
                    val temporary = exporter.create(incident, chunks, bookmarks, block, true)
                    try {
                        val partial = File(spool, "${block.blockHash}.partial")
                        temporary.copyTo(partial, overwrite = true)
                        java.io.RandomAccessFile(partial, "rw").use { it.fd.sync() }
                        com.example.security.EvidenceFiles.protect(partial)
                        check(partial.renameTo(archive))
                        prefs.edit().putString(archiveReceipt, Sha256Util.hashFile(archive)).commit()
                    } finally { temporary.delete() }
                }
                packageHash = Sha256Util.hashFile(archive); packageKey = base + "package_$packageHash.zip"
                report("Saving complete sealed evidence package")
                put(context, archive, packageKey, "application/zip", packageHash)
            }
            if (auth(context).currentUser?.uid != user.uid) throw BackupBlocked("Account changed. Sign in to the original account to finish saving.")
            val engine = (context.applicationContext as EviddexApplication).recorderEngine.status.value
            val state = if (incident.isSealed) "sealed" else if (engine.incidentId == id && engine.isRecording && !engine.isRecovering) "recording" else "needs_recovery"
            val languages = Regex("language=([a-z,-]+)").findAll(incident.transcript).flatMap { it.groupValues[1].split(',').asSequence() }.filter { it in listOf("en", "es") }.distinct().toList()
            val cloud = FirebaseFirestore.getInstance(firebase(context), config(context).optString("firestoreDatabaseId", "(default)"))
            cloud.collection("users").document(user.uid).collection("evidence").document(id).set(mapOf(
                "schema" to "eviddex-native-v2", "id" to id, "userId" to user.uid, "title" to incident.title,
                "caseNumber" to incident.caseNumber, "timestamp" to incident.timestamp, "mediaType" to incident.mediaType.lowercase(),
                "durationMs" to incident.durationMs, "chunksCount" to chunks.size, "totalBytes" to incident.totalSizeBytes,
                "captureState" to state, "cloudSynced" to incident.isSealed, "cloudStorageKey" to packageKey,
                "packageSha256" to packageHash, "manifestStorageKey" to manifestKey, "manifestSha256" to manifestHash,
                "blockHash" to (block?.blockHash ?: ""), "languages" to languages,
                "transcriptPreview" to incident.transcript.take(16000), "transcriptIncluded" to true,
                "speakerLabels" to "acoustic estimates", "bookmarkCount" to bookmarks.size, "backedUpAt" to FieldValue.serverTimestamp()
            )).awaitCloud()
            prefs.edit().putLong("uploaded:$id", revision).putLong("backed-media-ms:$id", incident.durationMs).putLong("backup-receipt-time:$id", System.currentTimeMillis()).apply()
            if (incident.isSealed && block != null) {
                prefs.edit().putString("sealed:$id", block.blockHash).apply()
                status(context, id, "complete", "Cloud backup complete: recording, transcript, bookmarks and seal")
                spool.deleteRecursively()
            } else {
                status(context, id, "saved", "Cloud saved ${chunks.size} segments and current transcript; final seal pending.")
                manifestFile.delete()
            }
        }
    }
}

class EvidenceBackupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        (applicationContext as EviddexApplication).storageState.first { it == null || it.startsWith("Storage remains locked:") }
        if ((applicationContext as EviddexApplication).storageState.value != null) return Result.retry()
        val id = inputData.getString("incidentId") ?: return Result.failure()
        val prefs = EvidenceCloudBackup.preferences(applicationContext)
        return try {
            if (prefs.getLong("uploaded:$id", -1) < prefs.getLong("revision:$id", 0)) {
                EvidenceCloudBackup.upload(applicationContext, id) { setProgress(workDataOf("message" to it)) }
            }
            Result.success(workDataOf("message" to prefs.getString("message:$id", "Cloud saved")))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            val permanent = e is BackupBlocked || e is IllegalArgumentException ||
                (e is StorageException && e.errorCode in listOf(StorageException.ERROR_NOT_AUTHENTICATED, StorageException.ERROR_NOT_AUTHORIZED, StorageException.ERROR_BUCKET_NOT_FOUND)) ||
                (e is FirebaseFirestoreException && e.code in listOf(FirebaseFirestoreException.Code.PERMISSION_DENIED, FirebaseFirestoreException.Code.UNAUTHENTICATED, FirebaseFirestoreException.Code.INVALID_ARGUMENT))
            val message = e.message ?: "Cloud connection interrupted. Device evidence is saved."
            EvidenceCloudBackup.status(applicationContext, id, if (permanent) "blocked" else "retrying", message)
            if (permanent) Result.failure(workDataOf("message" to message)) else Result.retry()
        }
    }
}
