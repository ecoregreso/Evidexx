package com.example.export

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.data.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Portable local evidence package, with recorded media and the stored seal. */
class EvidencePackageExporter(private val context: Context) {
    fun manifest(incident: Incident, chunks: List<EvidenceChunk>, bookmarks: List<IncidentBookmark>, block: LedgerBlock?, verified: Boolean): JSONObject {
        if (verified) {
            require(block != null && incident.isSealed) { "A final seal is required for verified export." }
            com.example.cloud.ImportedEvidence.verify(com.example.cloud.CloudVaultRestore.Snapshot(incident,chunks,bookmarks,block))
        }
        return JSONObject().apply {
                    put("format", "eviddex-local-evidence-v1")
                    put("localIntegrityCheck", if (verified) "passed" else "not_verified")
                    put("metadataProtected", verified && block?.sealVersion == 2)
                    put("canonicalMetadata", com.example.crypto.EvidenceSeal.metadataPayload(incident, chunks, bookmarks))
                    put("incidentId", incident.id); put("caseNumber", incident.caseNumber)
                    put("title", incident.title); put("timestamp", incident.timestamp)
                    put("mediaType", incident.mediaType); put("durationMs", incident.durationMs)
                    put("recoveryArtifacts", JSONArray(com.example.recorder.RecoveryArtifacts.entries(incident.transcript)))
                    put("transcript", incident.transcript); put("genesisHash", incident.genesisHash)
                    put("finalChainHash", incident.finalChainHash); put("merkleRoot", incident.merkleRoot)
                    put("latitude", incident.latitude); put("longitude", incident.longitude); put("altitude", incident.altitude)
                    put("locationDescription", incident.locationDescription); put("officerOrSubjectInfo", incident.officerOrSubjectInfo)
                    put("totalChunks", incident.totalChunks); put("totalSizeBytes", incident.totalSizeBytes)
                    put("isSealed", incident.isSealed); put("isTampered", incident.isTampered); put("isDecoy", incident.isDecoy)
                    put("bookmarks", JSONArray().apply { bookmarks.forEach { b -> put(JSONObject().apply {
                        put("bookmarkId", b.bookmarkId); put("tag", b.tag); put("notes", b.notes); put("timestampMs", b.timestampMs)
                        put("elapsedDurationMs", b.elapsedDurationMs); put("latitude", b.latitude); put("longitude", b.longitude)
                        put("bookmarkHash", b.bookmarkHash)
                    }) } })
                    put("chunks", JSONArray().apply { chunks.forEach { c -> put(JSONObject().apply {
                        put("chunkId", c.chunkId); put("chunkIndex", c.chunkIndex); put("file", "media/chunk_${c.chunkIndex}.${if (incident.mediaType == "VIDEO") "mp4" else "wav"}")
                        put("durationMs", c.durationMs); put("byteLength", c.byteLength); put("timestamp", c.timestamp)
                        put("chunkContentHash", c.chunkContentHash); put("prevChainHash", c.prevChainHash); put("chainedHash", c.chainedHash)
                        put("latitude", c.latitude); put("longitude", c.longitude); put("motionIntensity", c.motionIntensity)
                        put("orientationDegrees", c.orientationDegrees)
                    }) } })
                    block?.let { b -> put("seal", JSONObject().apply {
                        put("blockNumber", b.blockNumber); put("blockHash", b.blockHash); put("prevBlockHash", b.prevBlockHash)
                        put("sealVersion", b.sealVersion); put("metadataHash", b.metadataHash); put("timestamp", b.timestamp)
                        put("caseNumber", b.caseNumber); put("incidentId", b.incidentId); put("merkleRoot", b.merkleRoot)
                        put("chunkCount", b.chunkCount); put("byteSize", b.byteSize)
                    }) }
                }
    }
    fun create(incident: Incident, chunks: List<EvidenceChunk>, bookmarks: List<IncidentBookmark>, block: LedgerBlock?, verified: Boolean): File {
        val originalDirectory=File(context.filesDir,"vault/${incident.id}")
        val rawFiles=originalDirectory.listFiles().orEmpty().filter { it.isFile && (it.name.matches(Regex("audio_chunk_[0-9]+\\.wav")) || it.name.matches(Regex("video_[0-9]+\\.mp4"))) && chunks.none { c -> File(c.filePath).canonicalPath==it.canonicalPath } }
        require(chunks.isNotEmpty() || rawFiles.isNotEmpty()) { "This record contains no media files." }
        if(block != null || incident.isSealed) {
            require(block != null && incident.isSealed) { "Sealed record has no matching seal." }
            com.example.cloud.ImportedEvidence.verify(com.example.cloud.CloudVaultRestore.Snapshot(incident,chunks,bookmarks,block))
        }
        val directory = File(context.cacheDir, "evidence_exports").apply { mkdirs() }
        val output = File.createTempFile("EVIDDEX_", ".zip", directory)
        try {
            ZipOutputStream(output.outputStream()).use { zip ->
                val manifest = manifest(incident, chunks, bookmarks, block, verified)
                chunks.forEach { chunk ->
                    zip.putNextEntry(ZipEntry("media/chunk_${chunk.chunkIndex}.${if (incident.mediaType == "VIDEO") "mp4" else "wav"}").apply { time = 0L })
                    val digest = MessageDigest.getInstance("SHA-256")
                    var bytes = 0L
                    com.example.security.EvidenceFiles.open(File(chunk.filePath)).use { input ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            digest.update(buffer, 0, count); zip.write(buffer, 0, count); bytes += count
                        }
                    }
                    check(bytes == chunk.byteLength && digest.digest().joinToString("") { "%02x".format(it) } == chunk.chunkContentHash) {
                        "Media changed or is unreadable; export stopped."
                    }
                    zip.closeEntry()
                }
                rawFiles.forEach { file ->
                    zip.putNextEntry(ZipEntry("recovery/${file.name}"))
                    val digest=MessageDigest.getInstance("SHA-256");var length=0L
                    com.example.security.EvidenceFiles.open(file).use { input -> val buffer=ByteArray(8192);while(true) { val count=input.read(buffer);if(count<0)break;digest.update(buffer,0,count);zip.write(buffer,0,count);length+=count } }
                    val row=com.example.recorder.RecoveryArtifacts.entries(incident.transcript).firstOrNull { it.getString("sourceFile")==file.name }
                    if(row!=null)check(length==row.getLong("sourceBytes") && digest.digest().joinToString("") { "%02x".format(it) }==row.getString("sourceHash")) { "Retained original changed during export." }
                    zip.closeEntry()
                }
                zip.putNextEntry(ZipEntry("transcript.txt").apply { time = 0L }); zip.write(incident.transcript.toByteArray(Charsets.UTF_8)); zip.closeEntry()
                zip.putNextEntry(ZipEntry("manifest.json").apply { time = 0L }); zip.write(manifest.toString(2).toByteArray(Charsets.UTF_8)); zip.closeEntry()
            }
            return output
        } catch (error: Exception) { output.delete(); throw error }
    }
    fun share(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Export evidence package"))
    }
}
