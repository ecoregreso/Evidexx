package com.example.export

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import com.example.security.DeviceCipher
import com.example.security.EvidenceFiles
import com.example.security.VaultAccess
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File

/** The Activity owns the picker; this durable operation survives removal of the transcript card. */
class TranscriptExports(private val context: Context, private val access: VaultAccess) {
    private val directory = File(context.filesDir,"transcript_exports").apply { mkdirs() }
    private val journal = AtomicFile(File(directory,"operation.enc"))
    private val aad = "transcript-export-v1".toByteArray()
    private val mutex = operationLocks.getOrPut(journal.baseFile.canonicalPath) { Mutex() }
    companion object { private val operationLocks = java.util.concurrent.ConcurrentHashMap<String,Mutex>() }
    private val state = MutableStateFlow("Ready to export a script.")
    val feedback = state.asStateFlow()
    private fun read(): JSONObject? = if (!journal.baseFile.exists()) null else JSONObject(String(DeviceCipher.decrypt(journal.readFully(),aad),Charsets.UTF_8))
    private fun write(row: JSONObject?) {
        if (row == null) { journal.delete(); return }
        val out = journal.startWrite()
        try { out.write(DeviceCipher.encrypt(row.toString().toByteArray(Charsets.UTF_8),aad)); journal.finishWrite(out) }
        catch(e: Exception) { journal.failWrite(out); throw e }
    }
    suspend fun prepare(script: String, fileName: String) = mutex.withLock {
        access.requireReal(); val epoch = access.attemptEpoch()
        check(read() == null) { "An earlier script export is pending. Unlock to finish it or cancel the export." }
        val file = File.createTempFile("snapshot-",".txt",directory)
        try {
            file.outputStream().use { it.write(script.toByteArray(Charsets.UTF_8)); it.fd.sync() }; EvidenceFiles.protect(file)
            access.requireReal(); check(epoch == access.attemptEpoch()) { "Vault session changed; export cancelled." }
            write(JSONObject().put("file",file.name).put("createdAt",System.currentTimeMillis()).put("name",fileName))
            state.value = "Choose a destination. After returning, unlock the vault to complete the export."
        } catch(e: Exception) { file.delete(); throw e }
    }
    suspend fun destination(uri: Uri?) = mutex.withLock {
        try {
            val row = read() ?: return@withLock
            if (uri == null) { File(directory,row.getString("file")).delete(); write(null); state.value = "Script export cancelled; original evidence retained." }
            else { write(row.put("uri",uri.toString())); state.value = "Destination saved. Unlock the real vault to finish exporting the script." }
        } catch(e: Exception) { state.value="Script export pending: ${e.message}. Protected snapshot retained; cancel to choose a new destination." }
    }
    suspend fun resume() = mutex.withLock {
        val row = try { read() } catch(e: Exception) { state.value="Pending export journal is unreadable; protected snapshots retained. Cancel this export to continue.";return@withLock } ?: return@withLock
        if (!row.has("uri")) return@withLock
        try {
            access.requireReal(); val epoch = access.attemptEpoch()
            val name = row.getString("file"); check(name.matches(Regex("snapshot-[A-Za-z0-9_-]+\\.txt")))
            val file = File(directory,name)
            EvidenceFiles.open(file).use { input ->
                access.requireReal(); check(epoch == access.attemptEpoch())
                checkNotNull(context.contentResolver.openOutputStream(Uri.parse(row.getString("uri")),"wt")).use { output ->
                    val buffer = ByteArray(8192)
                    while (true) { val n=input.read(buffer); if(n<0)break; access.requireReal(); check(epoch==access.attemptEpoch()) { "Vault locked; export remains pending for retry." }; output.write(buffer,0,n) }
                }
            }
            file.delete(); write(null); state.value="Transcript script saved. Original evidence and seals retained."
        } catch(e: Exception) { state.value="Script export pending: ${e.message}. Unlock to retry; the protected snapshot is retained." }
    }
    suspend fun cancel() = mutex.withLock {
        // A damaged export journal must not trap the entire evidence vault.
        val row=runCatching { read() }.getOrNull()
        row?.optString("file")?.takeIf { it.matches(Regex("snapshot-[A-Za-z0-9_-]+\\.txt")) }?.let { File(directory,it).delete() }
        write(null);state.value="Script export cancelled; original evidence retained."
    }
    fun cleanup() {
        // Only old disposable export artifacts; never scan the evidence vault.
        val row = runCatching { read() }.getOrElse { state.value="Pending export journal is unreadable; protected snapshots retained. Cancel this export to choose a new destination.";null }
        val protectedName = row?.optString("file")
        if(row!=null || !journal.baseFile.exists()) directory.listFiles().orEmpty().filter { it.name.startsWith("snapshot-") && it.name != protectedName && System.currentTimeMillis()-it.lastModified()>86_400_000 }.forEach { it.delete() }
        context.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("transcript-") && it.extension=="txt" }.forEach { file ->
            if(System.currentTimeMillis()-file.lastModified()>86_400_000) file.delete()
            else {
                // Retain recent legacy snapshots, but remove their plaintext cache exposure.
                EvidenceFiles.protect(file)
                val retained=File(directory,"legacy-${file.name}")
                check(!retained.exists() && file.renameTo(retained)) { "A legacy script snapshot could not be relocated; protected file retained." }
            }
        }
        directory.listFiles().orEmpty().filter { it.name.startsWith("legacy-transcript-") && System.currentTimeMillis()-it.lastModified()>86_400_000 }.forEach { it.delete() }
    }
}
