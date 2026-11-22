package com.example.recorder

import android.content.Context
import androidx.room.withTransaction
import com.example.data.local.EvidenceDatabase
import com.example.data.model.EvidenceChunk
import com.example.crypto.Sha256Util
import com.example.security.EvidenceFiles
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** Reconciles synced media that survived a crash before its Room transaction. Never reseals automatically. */
object CaptureRecovery {
    fun requireSpace(directory:File, reserve:Long=128L*1024*1024) {
        check(directory.usableSpace >= reserve) { "Low storage: recording stopped to preserve completed evidence. Free space, then recover this record." }
    }
    suspend fun reconcile(context:Context, db:EvidenceDatabase, id:String, protect: (File)->Unit = EvidenceFiles::protect) = db.withTransaction {
        val dao=db.evidenceDao();var incident=checkNotNull(dao.getIncidentById(id))
        if(incident.isSealed || dao.getBlockForIncident(id)!=null) return@withTransaction
        val directory=File(context.filesDir,"vault/$id")
        val pattern=if(incident.mediaType=="VIDEO") Regex("video_(\\d+)\\.mp4") else Regex("audio_chunk_(\\d+)\\.wav")
        val registered=dao.getChunksForIncident(id)
        val files=directory.listFiles().orEmpty().mapNotNull { f -> pattern.matchEntire(f.name)?.groupValues?.get(1)?.toIntOrNull()?.let { it to f } }.sortedBy { it.first }
        var recovered=0
        var incomplete=""
        for((index,file) in files) {
            if(registered.any { it.chunkIndex==index }) continue
            check(index==incident.totalChunks) { "A media gap remains before segment $index. Original files retained; recovery cannot seal it." }
            var media=file
            val duration=try { duration(media,incident.mediaType) } catch(e:Exception) {
                if(incident.mediaType=="AUDIO") {
                    val salvage=runCatching { RecoveryArtifacts.salvage(file,index,protect) }.getOrNull()
                    if(salvage!=null) { media=salvage.first; incident=incident.copy(transcript=incident.transcript+"\n"+salvage.second);duration(media,"AUDIO") }
                    else { check(index==files.last().first) { "Media gap before later saved segments; originals retained." }; incomplete=" Last incomplete segment ${file.name} is retained separately and excluded from the seal.";break }
                } else { check(index==files.last().first) { "Media gap before later saved segments; originals retained." };incomplete=" Last incomplete segment ${file.name} is retained separately and excluded from the seal.";break }
            }
            protect(media)
            val hash=Sha256Util.hashFile(media);val length=EvidenceFiles.length(media)
            val chain=Sha256Util.computeChainedHash(incident.finalChainHash,index,length,hash)
            // Sensor readings and original callback time cannot be reconstructed after a crash.
            dao.insertChunk(EvidenceChunk(UUID.randomUUID().toString(),id,index,media.path,length,duration,file.lastModified(),hash,incident.finalChainHash,chain,0.0,0.0,0f,0f))
            incident=incident.copy(totalChunks=index+1,totalSizeBytes=incident.totalSizeBytes+length,durationMs=incident.durationMs+duration,finalChainHash=chain)
            recovered++
        }
        if(recovered>0 || incomplete.isNotEmpty()) dao.updateIncident(incident.copy(transcript=incident.transcript+"\nRECOVERY: $recovered completed segment(s) reconciled after interruption. Sensor provenance unavailable for recovered segments. Last unfinished segment and interruption gap may be missing.$incomplete"))
    }
    private fun duration(file:File,mode:String):Long {
        if(mode=="VIDEO") {
            validateVideoWithAudio(file)
            val data=EvidenceFiles.dataSource(file);val reader=android.media.MediaMetadataRetriever()
            return try { reader.setDataSource(data);checkNotNull(reader.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong().also { check(it>0) } }
            finally { reader.release();data.close() }
        }
        val bytes=EvidenceFiles.bytes(file)
        check(bytes.size>44 && String(bytes,0,4)=="RIFF" && String(bytes,8,4)=="WAVE" && String(bytes,36,4)=="data") { "Incomplete WAV retained for recovery; cannot certify it as complete." }
        val header=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val rate=header.getInt(28);val size=header.getInt(40)
        check(rate>0 && size>0 && size.toLong()+44==bytes.size.toLong()) { "Incomplete WAV retained; original media not changed." }
        return size*1000L/rate
    }
}
