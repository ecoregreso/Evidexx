package com.example.data.model

import androidx.room.Embedded
import androidx.room.Relation

/** Room reads these relations in one transaction; no cross-incident or half-updated UI context. */
data class EvidenceSnapshot(
    @Embedded val incident: Incident,
    @Relation(parentColumn = "id", entityColumn = "incidentId") val chunks: List<EvidenceChunk>,
    @Relation(parentColumn = "id", entityColumn = "incidentId") val bookmarks: List<IncidentBookmark>
)
