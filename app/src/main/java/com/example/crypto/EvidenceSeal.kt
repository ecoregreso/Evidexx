package com.example.crypto

import com.example.data.model.EvidenceChunk
import com.example.data.model.Incident
import com.example.data.model.IncidentBookmark
import com.example.data.model.LedgerBlock

/** V1 remains readable; V2 binds captured metadata and the transcript as well. */
object EvidenceSeal {
    private fun fields(vararg values: Any): String = values.joinToString("") {
        val value = it.toString()
        "${value.toByteArray(Charsets.UTF_8).size}:$value"
    }

    fun bookmarkHash(b: IncidentBookmark, version: Int): String =
        if (version == 1) Sha256Util.hashString(
            "${b.incidentId}:${b.elapsedDurationMs}:${b.tag}:${b.notes}:${b.latitude}:${b.longitude}"
        ) else Sha256Util.hashString(fields("EVIDDEX_BOOKMARK_V2", b.bookmarkId, b.incidentId,
            b.timestampMs, b.elapsedDurationMs, b.tag, b.notes, b.latitude, b.longitude))

    fun metadataPayload(i: Incident, chunks: List<EvidenceChunk>, bookmarks: List<IncidentBookmark>): String = buildString {
            append(fields("EVIDDEX_METADATA_V2", i.id, i.caseNumber, i.title, i.timestamp,
                i.mediaType, i.durationMs, i.totalChunks, i.totalSizeBytes, i.genesisHash,
                i.finalChainHash, i.merkleRoot, i.isSealed, i.latitude, i.longitude,
                i.altitude, i.locationDescription, i.officerOrSubjectInfo, i.transcript, i.isDecoy))
            chunks.forEach { c ->
                // Paths may change on relocation; the file contents are bound by their hash.
                append(fields("CHUNK", c.chunkId, c.incidentId, c.chunkIndex, c.byteLength,
                    c.durationMs, c.timestamp, c.chunkContentHash, c.prevChainHash,
                    c.chainedHash, c.latitude, c.longitude, c.motionIntensity, c.orientationDegrees))
            }
            bookmarks.forEach { b ->
                append(fields("BOOKMARK", b.bookmarkId, b.incidentId, b.timestampMs,
                    b.elapsedDurationMs, b.tag, b.notes, b.latitude, b.longitude, b.bookmarkHash))
            }
        }

    fun metadataHash(i: Incident, chunks: List<EvidenceChunk>, bookmarks: List<IncidentBookmark>): String =
        Sha256Util.hashString(metadataPayload(i, chunks, bookmarks))

    fun blockHash(b: LedgerBlock): String = if (b.sealVersion == 1) {
        Sha256Util.hashString("${b.prevBlockHash}:${b.incidentId}:${b.caseNumber}:${b.merkleRoot}:${b.byteSize}:${b.chunkCount}")
    } else {
        Sha256Util.hashString(fields("EVIDDEX_LEDGER_V2", b.prevBlockHash, b.incidentId,
            b.caseNumber, b.timestamp, b.merkleRoot, b.byteSize, b.chunkCount, b.metadataHash))
    }
}
