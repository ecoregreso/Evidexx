package com.example.cloud

import android.content.Context
import androidx.room.withTransaction
import com.example.EviddexApplication
import com.example.crypto.*
import com.example.data.model.*
import com.example.security.EvidenceFiles
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Import cloud snapshots beside the device ledger. No local row or original block number is rewritten. */
object CloudVaultRestore {
    data class CloudChoice(val id: String,val title: String,val state: String)
    suspend fun choices(context: Context): List<CloudChoice> = withContext(Dispatchers.IO) {
        val app=context.applicationContext as EviddexApplication;app.vaultAccess.requireReal();val epoch=app.vaultAccess.attemptEpoch()
        val user=EvidenceCloudBackup.auth(context).currentUser ?: error("Sign in first.")
        val cloud=FirebaseFirestore.getInstance(EvidenceCloudBackup.firebase(context),EvidenceCloudBackup.config(context).optString("firestoreDatabaseId","(default)"))
        val docs=cloud.collection("users").document(user.uid).collection("evidence").get().awaitCloud().documents
        app.vaultAccess.requireReal();check(epoch==app.vaultAccess.attemptEpoch() && EvidenceCloudBackup.auth(context).currentUser?.uid==user.uid)
        docs.filter { it.getString("schema")=="eviddex-native-v2" }.map { CloudChoice(it.id,it.getString("title") ?: it.id,it.getString("captureState") ?: "unfinished") }
    }
    suspend fun restore(context: Context, selectedIds: Set<String>? = null): Int = withContext(Dispatchers.IO) {
        val app = context.applicationContext as EviddexApplication
        app.vaultAccess.requireReal(); val epoch = app.vaultAccess.attemptEpoch()
        check(!app.recorderEngine.status.value.isRecording && !app.recorderEngine.status.value.isFinalizing) { "Stop capture/finalization before importing cloud copies." }
        val user = EvidenceCloudBackup.auth(context).currentUser ?: error("Sign in to your original cloud account first.")
        check(!user.isAnonymous) { "Use a permanent account." }
        val cloud = FirebaseFirestore.getInstance(EvidenceCloudBackup.firebase(context),EvidenceCloudBackup.config(context).optString("firestoreDatabaseId","(default)"))
        val documents = cloud.collection("users").document(user.uid).collection("evidence").get().awaitCloud().documents.filter { it.getString("schema")=="eviddex-native-v2" && (selectedIds == null || it.id in selectedIds) }
        check(documents.isNotEmpty()) { "No selected native cloud evidence was found." }
        val storage = FirebaseStorage.getInstance(EvidenceCloudBackup.firebase(context)).reference
        var imported = 0
        for (document in documents) {
            app.vaultAccess.requireReal(); check(epoch == app.vaultAccess.attemptEpoch() && EvidenceCloudBackup.auth(context).currentUser?.uid == user.uid) { "Account or vault session changed; imports already completed are retained." }
            check(document.id.matches(Regex("[A-Za-z0-9_-]{1,100}")))
            val prefix = "users/${user.uid}/evidence/${document.id}/"
            val key = document.getString("manifestStorageKey") ?: error("Cloud manifest missing")
            check(key.startsWith(prefix) && !key.removePrefix(prefix).contains('/') && !key.contains(".."))
            val bytes = storage.child(key).getBytes(16L*1024*1024).awaitCloud()
            val hash = Sha256Util.hashBytes(bytes)
            check(hash == document.getString("manifestSha256")) { "Cloud manifest digest mismatch; original device vault unchanged." }
            val manifest = JSONObject(String(bytes,Charsets.UTF_8))
            check(manifest.getString("incidentId") == document.id)
            check(manifest.getBoolean("isSealed") == (document.getString("captureState") == "sealed")) { "Cloud index and manifest seal states differ." }
            if (ImportedEvidence.exists(context,user.uid,document.id,hash)) continue
            ImportedEvidence.import(context,user.uid,bytes,hash,epoch, download = { chunk, target, mode ->
                com.example.recorder.CaptureRecovery.requireSpace(context.filesDir,chunk.byteLength+128L*1024*1024)
                check(chunk.byteLength in 45..70L*1024*1024)
                val extension = if(mode=="VIDEO") "mp4" else "wav"
                storage.child(prefix+"chunk_${chunk.chunkIndex}_${chunk.chunkContentHash}.$extension").getFile(target).awaitCloud()
            }, downloadOriginal = { row,target ->
                val originalHash=row.getString("sourceHash");check(originalHash.matches(Regex("[a-f0-9]{64}")) && row.getLong("sourceBytes") in 1..70L*1024*1024)
                val stored=row.optString("storageFile").takeIf { it.isNotEmpty() } ?: "chunk_${row.getString("sourceFile").removePrefix("audio_chunk_").removeSuffix(".wav")}_$originalHash.wav"
                check(stored.matches(Regex("chunk_[0-9]+_${originalHash}\\.(wav|mp4)")))
                storage.child(prefix+stored).getFile(target).awaitCloud()
            })
            imported++
        }
        ImportedEvidence.refresh(context)
        imported
    }
    data class Snapshot(val incident: Incident, val chunks: List<EvidenceChunk>, val bookmarks: List<IncidentBookmark>, val block: LedgerBlock?)
    internal fun parseAny(m: JSONObject, dir: File): Snapshot {
        if (m.getBoolean("isSealed")) { val r=parse(m,dir); return Snapshot(r.incident,r.chunks,r.bookmarks,r.block) }
        // Parse the same stored fields without manufacturing a seal for unfinished capture.
        val copy=JSONObject(m.toString()); val id=m.getString("incidentId")
        copy.put("seal",JSONObject().put("blockNumber",0).put("incidentId",id).put("caseNumber",m.getString("caseNumber")).put("timestamp",0)
            .put("prevBlockHash",Sha256Util.GENESIS_HASH).put("blockHash","").put("merkleRoot",m.getString("merkleRoot")).put("chunkCount",m.getInt("totalChunks")).put("byteSize",m.getLong("totalSizeBytes")).put("sealVersion",2).put("metadataHash",""))
        val r=parse(copy,dir,validateSeal=false)
        return Snapshot(r.incident,r.chunks,r.bookmarks,null)
    }
    data class Record(val incident:Incident,val chunks:List<EvidenceChunk>,val bookmarks:List<IncidentBookmark>,val block:LedgerBlock)
    internal fun parse(m:JSONObject,dir:File,validateSeal: Boolean = true):Record {
        val id=m.getString("incidentId")
        require(m.getString("format")=="eviddex-local-evidence-v1")
        val i=Incident(id,m.getString("caseNumber"),m.getString("title"),m.getLong("timestamp"),m.getString("mediaType"),m.getLong("durationMs"),m.getInt("totalChunks"),m.getLong("totalSizeBytes"),m.getString("genesisHash"),m.getString("finalChainHash"),m.getString("merkleRoot"),m.getBoolean("isSealed"),m.optBoolean("isTampered"),m.getDouble("latitude"),m.getDouble("longitude"),m.getDouble("altitude"),m.getString("locationDescription"),m.getString("officerOrSubjectInfo"),m.getString("transcript"),isDecoy=m.optBoolean("isDecoy"))
        require(i.mediaType in listOf("AUDIO","VIDEO") && !i.isDecoy)
        val cs=m.getJSONArray("chunks");val chunks=(0 until cs.length()).map { n -> val c=cs.getJSONObject(n)
            require(c.getInt("chunkIndex")==n && c.getString("chunkContentHash").matches(Regex("[a-f0-9]{64}")))
            EvidenceChunk(c.getString("chunkId"),id,n,File(dir,"chunk_$n.${if(i.mediaType=="VIDEO") "mp4" else "wav"}").path,c.getLong("byteLength"),c.getLong("durationMs"),c.getLong("timestamp"),c.getString("chunkContentHash"),c.getString("prevChainHash"),c.getString("chainedHash"),c.getDouble("latitude"),c.getDouble("longitude"),c.getDouble("motionIntensity").toFloat(),c.getDouble("orientationDegrees").toFloat()) }
        val bs=m.getJSONArray("bookmarks");val bookmarks=(0 until bs.length()).map { n -> val b=bs.getJSONObject(n);IncidentBookmark(b.getString("bookmarkId"),id,b.getLong("timestampMs"),b.getLong("elapsedDurationMs"),b.getString("tag"),b.getString("notes"),b.getDouble("latitude"),b.getDouble("longitude"),b.getString("bookmarkHash")) }
        val b=m.getJSONObject("seal");val block=LedgerBlock(blockNumber=b.getLong("blockNumber"),incidentId=b.getString("incidentId"),caseNumber=b.getString("caseNumber"),timestamp=b.getLong("timestamp"),prevBlockHash=b.getString("prevBlockHash"),blockHash=b.getString("blockHash"),merkleRoot=b.getString("merkleRoot"),chunkCount=b.getInt("chunkCount"),byteSize=b.getLong("byteSize"),isVerified=true,sealVersion=b.getInt("sealVersion"),metadataHash=b.getString("metadataHash"))
        if (validateSeal) {
        require(i.isSealed && block.incidentId==id && block.blockHash==EvidenceSeal.blockHash(block))
        require(block.sealVersion in 1..2 && (block.sealVersion==1 || block.metadataHash==EvidenceSeal.metadataHash(i,chunks,bookmarks))) { "Unsupported or mismatched metadata seal." }
        }
        return Record(i,chunks,bookmarks,block)
    }
}
