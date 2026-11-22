package com.example.pdf

import com.example.data.model.*

/** Report text is derived only from stored facts. No fabricated summaries or legal conclusions. */
object EvidenceReport {
    fun sections(i: Incident, bookmarks: List<IncidentBookmark>, chunks: List<EvidenceChunk>, verified: Boolean,
                 custodian: String = "", jurisdiction: String = ""): List<String> = buildList {
        add("EVIDDEX EVIDENCE REPORT")
        add("Case: ${i.caseNumber}\nTitle: ${i.title}\nIncident ID: ${i.id}")
        add("Device start time (UTC): ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(i.timestamp))}")
        add("Custodian (user supplied): ${custodian.ifBlank { "Not supplied" }}\nJurisdiction label (user supplied): ${jurisdiction.ifBlank { "Not supplied" }}")
        add("Media: ${i.mediaType}\nDuration: ${i.durationMs} ms\nStored segments: ${chunks.size}\nStored bytes: ${chunks.sumOf { it.byteLength }}\nCapture state: ${if (i.isSealed) "Sealed" else "UNSEALED"}")
        add("Integrity: ${if (verified) "LOCAL CONSISTENCY CHECK PASSED" else "NOT VERIFIED"}. This check compares available files and metadata with their stored seal. It does not establish identity, accuracy, an independent recording timestamp, or legal admissibility. Legacy version-1 seals do not protect transcripts or metadata.")
        add("Recorded location: ${if (i.latitude == 0.0 && i.longitude == 0.0) "Unavailable or not established" else "${i.latitude}, ${i.longitude}; altitude ${i.altitude} m"}. Device readings can be inaccurate; a coordinate alone does not establish freshness or authenticity.")
        add("Genesis hash: ${i.genesisHash}\nFinal media chain: ${i.finalChainHash}\nMerkle root: ${i.merkleRoot.ifBlank { "Not sealed" }}")
        add("BOOKMARKS (${bookmarks.size})")
        if (bookmarks.isEmpty()) add("No stored bookmarks.")
        bookmarks.forEach { add("+${it.elapsedDurationMs} ms | ${it.tag}\n${it.notes}\nBookmark hash: ${it.bookmarkHash}") }
        add("COMPLETE STORED SCRIPT\nMachine transcription, speaker labels and language labels are estimates. Review the original audio. No text below has been corrected or independently validated for this report.")
        add(i.transcript.ifBlank { "No transcript stored." })
        add("STORED ANALYSIS (separate from original evidence)")
        add(i.aiExecutiveSummary.ifBlank { "No analysis stored. No automated conclusion is supplied." })
        if (i.aiTimeline.isNotBlank()) add("Stored analysis timeline\n${i.aiTimeline}")
        if (i.aiInconsistencies.isNotBlank()) add("Stored analysis observations\n${i.aiInconsistencies}")
        if (i.aiSuggestedQuestions.isNotBlank()) add("Stored suggested questions\n${i.aiSuggestedQuestions}")
        add("MEDIA INVENTORY")
        chunks.forEach { add("Segment ${it.chunkIndex}: ${it.durationMs} ms, ${it.byteLength} bytes\nSHA-256: ${it.chunkContentHash}\nPrevious chain: ${it.prevChainHash}\nChain: ${it.chainedHash}") }
        add("This readable report is a derivative of the stored record. Keep the original media, transcript and manifest in the evidence ZIP for verification. User-entered report labels are not part of the original seal.")
    }
}
