package com.example.cloud

import android.content.Context
import com.example.EviddexApplication
import com.example.crypto.*
import com.example.data.model.EvidenceChunk
import com.example.security.EvidenceFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ImportedRecord(val key: String, val owner: String, val manifestHash: String, val directory: File, val snapshot: CloudVaultRestore.Snapshot, val failure: String? = null)

/** Each source snapshot has its own namespace, even when independent devices both sealed block 1. */
object ImportedEvidence {
    private val state = MutableStateFlow<List<ImportedRecord>>(emptyList())
    val records = state.asStateFlow()
    private fun root(context: Context) = File(context.filesDir,"imported_evidence").apply { mkdirs() }
    private fun name(uid: String,id: String,hash: String) = Sha256Util.hashBytes(uid.toByteArray()) + "_" + id + "_" + hash
    /** A present but damaged folder is not a cache hit. Never erase it during repair. */
    fun exists(context: Context,uid: String,id: String,hash: String): Boolean = runCatching {
        val folder=File(root(context),name(uid,id,hash))
        val record=read(folder)
        check(record.owner==uid && record.manifestHash==hash && record.snapshot.incident.id==id)
        verify(record);true
    }.getOrDefault(false)
    private fun read(folder: File): ImportedRecord {
        val source=JSONObject(String(EvidenceFiles.bytes(File(folder,"source.json")),Charsets.UTF_8))
        val owner=source.getString("owner");val hash=source.getString("manifestHash")
        val bytes=EvidenceFiles.bytes(File(folder,"manifest.json"))
        check(Sha256Util.hashBytes(bytes)==hash) { "Stored manifest digest mismatch." }
        val manifest=JSONObject(String(bytes,Charsets.UTF_8))
        verifyRetained(manifest,folder)
        val snapshot=CloudVaultRestore.parseAny(manifest,folder)
        check(snapshot.incident.id.matches(Regex("[A-Za-z0-9_-]{1,100}")) && folder.name==name(owner,snapshot.incident.id,hash)) { "Imported source identity mismatch." }
        return ImportedRecord("import:${folder.name}",owner,hash,folder,snapshot)
    }
    /** Recheck the current protected source and manifest, not an earlier UI parse. */
    fun verify(record: ImportedRecord): IntegrityResult.Valid {
        val current=read(record.directory)
        check(current.key==record.key && current.owner==record.owner && current.manifestHash==record.manifestHash && current.snapshot.incident.id==record.snapshot.incident.id) { "Imported source identity changed." }
        return verify(current.snapshot)
    }
    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        state.value = root(context).listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".partial-") }.map { folder ->
            try { read(folder).also { verify(it) } } catch(e: Exception) {
                // Keep an addressable failed entry even when neither protected JSON file can be read.
                val previous=state.value.firstOrNull { it.directory==folder }
                previous?.copy(failure=e.message ?: "Imported copy unreadable.") ?: ImportedRecord("import:${folder.name}","Unknown source","",folder,
                    CloudVaultRestore.Snapshot(com.example.data.model.Incident(folder.name,"IMPORT","Damaged imported copy",folder.lastModified(),"AUDIO",0,0,0,Sha256Util.GENESIS_HASH,Sha256Util.GENESIS_HASH,"",false),emptyList(),emptyList(),null),e.message ?: "Imported copy unreadable.")
            }
        }.sortedByDescending { it.snapshot.incident.timestamp }
    }
    suspend fun import(context: Context,owner: String,bytes: ByteArray,hash: String,epoch: Long,
        download: suspend (EvidenceChunk,File,String)->Unit, downloadOriginal: suspend (JSONObject,File)->Unit = { _, _ -> error("Recovery original download is required.") }): ImportedRecord {
        val app=context.applicationContext as EviddexApplication
        val folder=File(root(context),".partial-${UUID.randomUUID()}").apply { mkdirs() }
        var committed=false
        try {
            check(Sha256Util.hashBytes(bytes)==hash)
            val snapshot=CloudVaultRestore.parseAny(JSONObject(String(bytes,Charsets.UTF_8)),folder)
            snapshot.chunks.forEach { chunk ->
                app.vaultAccess.requireReal(); check(epoch==app.vaultAccess.attemptEpoch() && EvidenceCloudBackup.auth(context).currentUser?.uid==owner)
                val file=File(chunk.filePath); download(chunk,file,snapshot.incident.mediaType)
                check(EvidenceFiles.length(file)==chunk.byteLength && Sha256Util.hashFile(file)==chunk.chunkContentHash) { "Imported media digest mismatch." }
                EvidenceFiles.protect(file)
            }
            com.example.recorder.RecoveryArtifacts.entries(snapshot.incident.transcript).forEach { row ->
                val name=row.getString("sourceFile");check(name.matches(Regex("audio_chunk_[0-9]+\\.wav")))
                val file=File(folder,name);downloadOriginal(row,file)
                check(EvidenceFiles.length(file)==row.getLong("sourceBytes") && Sha256Util.hashFile(file)==row.getString("sourceHash"));EvidenceFiles.protect(file)
            }
            val manifest=JSONObject(String(bytes,Charsets.UTF_8))
            retained(manifest).forEach { row ->
                val file=File(folder,row.getString("sourceFile"));downloadOriginal(row,file);EvidenceFiles.protect(file)
            }
            verifyRetained(manifest,folder)
            verify(snapshot)
            fun protectedFile(name: String,data: ByteArray) { File(folder,name).apply { outputStream().use { it.write(data);it.fd.sync() }; EvidenceFiles.protect(this) } }
            protectedFile("manifest.json",bytes)
            protectedFile("source.json",JSONObject().put("owner",owner).put("manifestHash",hash).toString().toByteArray())
            app.vaultAccess.requireReal(); check(epoch==app.vaultAccess.attemptEpoch() && EvidenceCloudBackup.auth(context).currentUser?.uid==owner)
            val destination=File(root(context),name(owner,snapshot.incident.id,hash))
            if(destination.exists()) {
                check(!exists(context,owner,snapshot.incident.id,hash)) { "Healthy snapshot already imported." }
                val quarantine=File(root(context),".damaged-${Sha256Util.hashString(destination.name)}-${UUID.randomUUID()}")
                check(destination.renameTo(quarantine)) { "Could not retain damaged copy; repair stopped." }
                if(!folder.renameTo(destination)) {
                    check(quarantine.renameTo(destination)) { "Commit failed; damaged original retained in ${quarantine.name}." }
                    error("Storage commit failed; damaged original retained.")
                }
            } else check(folder.renameTo(destination)) { "Storage commit failed; device ledger unchanged." }
            committed=true
            return ImportedRecord("import:${destination.name}",owner,hash,destination,CloudVaultRestore.parseAny(JSONObject(String(bytes,Charsets.UTF_8)),destination))
        } finally { if(!committed)folder.deleteRecursively() }
    }
    private fun retained(manifest: JSONObject): List<JSONObject> {
        val rows=manifest.optJSONArray("retainedRawFiles") ?: return emptyList()
        check(!manifest.getBoolean("isSealed") || rows.length()==0) { "Raw incomplete files must not claim a final seal." }
        return (0 until rows.length()).map { rows.getJSONObject(it).also { row ->
            check(row.getString("sourceFile").matches(Regex("(audio_chunk_[0-9]+\\.wav|video_[0-9]+\\.mp4)")))
            check(row.getString("sourceHash").matches(Regex("[a-f0-9]{64}")))
        } }
    }
    private fun verifyRetained(manifest: JSONObject,folder: File) {
        retained(manifest).forEach { row -> val file=File(folder,row.getString("sourceFile"))
            check(EvidenceFiles.length(file)==row.getLong("sourceBytes") && Sha256Util.hashFile(file)==row.getString("sourceHash")) { "Retained incomplete original changed." }
        }
    }
    /** Single snapshot validation does not claim a complete source-device ledger audit. */
    fun verify(snapshot: CloudVaultRestore.Snapshot): IntegrityResult.Valid {
        val (incident,chunks,bookmarks,block)=snapshot
        check(chunks.size==incident.totalChunks)
        var previous=incident.genesisHash; var size=0L; val hashes=mutableListOf<String>()
        chunks.forEachIndexed { index,c ->
            val file=File(c.filePath)
            check(c.incidentId==incident.id && c.chunkIndex==index && c.prevChainHash==previous && EvidenceFiles.length(file)==c.byteLength && Sha256Util.hashFile(file)==c.chunkContentHash) { "Imported media sequence/hash mismatch." }
            check(c.chainedHash==Sha256Util.computeChainedHash(previous,index,c.byteLength,c.chunkContentHash))
            previous=c.chainedHash;size=Math.addExact(size,c.byteLength);hashes.add(c.chunkContentHash)
        }
        check(size==incident.totalSizeBytes && previous==incident.finalChainHash)
        if(block!=null) {
            com.example.recorder.RecoveryArtifacts.validate(incident,chunks)
            check(block.incidentId==incident.id && block.sealVersion in 1..2 && incident.isSealed && chunks.isNotEmpty() && block.chunkCount==chunks.size && block.byteSize==size && block.caseNumber==incident.caseNumber && (incident.genesisHash==Sha256Util.GENESIS_HASH || block.sealVersion==1 && incident.genesisHash==block.prevBlockHash))
            bookmarks.forEach { check(it.incidentId==incident.id && it.bookmarkHash==EvidenceSeal.bookmarkHash(it,block.sealVersion));hashes.add(it.bookmarkHash) }
            check(MerkleTreeUtil.calculateMerkleRoot(hashes)==block.merkleRoot && incident.merkleRoot==block.merkleRoot)
            check(block.blockHash==EvidenceSeal.blockHash(block) && (block.sealVersion==1 || block.metadataHash==EvidenceSeal.metadataHash(incident,chunks,bookmarks)))
        } else check(!incident.isSealed)
        return IntegrityResult.Valid(if(block==null)0 else 1,chunks.size,legacyBlocks=if(block?.sealVersion==1)1 else 0,coverageWarnings=com.example.recorder.RecoveryArtifacts.coverageWarnings(incident,chunks))
    }
    fun export(context: Context,record: ImportedRecord): File {
        (context.applicationContext as EviddexApplication).vaultAccess.requireReal()
        verify(record)
        val current=read(record.directory)
        val snapshot=current.snapshot
        val bytes=EvidenceFiles.bytes(File(record.directory,"manifest.json"));check(Sha256Util.hashBytes(bytes)==record.manifestHash)
        val output=File.createTempFile("EVIDDEX_IMPORTED_",".zip",File(context.cacheDir,"evidence_exports").apply { mkdirs() })
        try { ZipOutputStream(output.outputStream()).use { zip ->
            fun entry(name: String,data: ByteArray) { zip.putNextEntry(ZipEntry(name));zip.write(data);zip.closeEntry() }
            entry("manifest.json",bytes);entry("transcript.txt",snapshot.incident.transcript.toByteArray(Charsets.UTF_8))
            snapshot.chunks.forEach { chunk ->
                val data=EvidenceFiles.bytes(File(chunk.filePath));check(data.size.toLong()==chunk.byteLength && Sha256Util.hashBytes(data)==chunk.chunkContentHash) { "Media changed during export." }
                entry("media/chunk_${chunk.chunkIndex}.${if(snapshot.incident.mediaType=="VIDEO")"mp4" else "wav"}",data)
            }
            com.example.recorder.RecoveryArtifacts.entries(snapshot.incident.transcript).forEach { row ->
                val data=EvidenceFiles.bytes(File(record.directory,row.getString("sourceFile")));check(data.size.toLong()==row.getLong("sourceBytes") && Sha256Util.hashBytes(data)==row.getString("sourceHash"))
                entry("recovery/${row.getString("sourceFile")}",data)
            }
            retained(JSONObject(String(bytes,Charsets.UTF_8))).forEach { row ->
                val data=EvidenceFiles.bytes(File(record.directory,row.getString("sourceFile")));check(data.size.toLong()==row.getLong("sourceBytes") && Sha256Util.hashBytes(data)==row.getString("sourceHash"))
                entry("recovery/${row.getString("sourceFile")}",data)
            }
            entry("import-source.json",EvidenceFiles.bytes(File(record.directory,"source.json")))
        };return output } catch(e:Exception) { output.delete();throw e }
    }
}
