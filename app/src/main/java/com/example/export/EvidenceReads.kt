package com.example.export

import androidx.room.withTransaction
import com.example.data.local.EvidenceDatabase
import com.example.cloud.CloudVaultRestore
import com.example.cloud.ImportedEvidence

object EvidenceReads {
    suspend fun snapshot(db: EvidenceDatabase, id: String): CloudVaultRestore.Snapshot = db.withTransaction {
        val dao=db.evidenceDao()
        CloudVaultRestore.Snapshot(checkNotNull(dao.getIncidentById(id)),dao.getChunksForIncident(id),dao.getBookmarksForIncident(id),dao.getBlockForIncident(id))
    }
    fun verify(snapshot: CloudVaultRestore.Snapshot): Boolean {
        if (!snapshot.incident.isSealed && snapshot.block==null) return false
        check(snapshot.block!=null && snapshot.incident.isSealed) { "Sealed incident has no matching ledger block." }
        ImportedEvidence.verify(snapshot)
        return true
    }
}
