package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.model.EvidenceChunk
import com.example.data.model.Incident
import com.example.data.model.IncidentBookmark
import com.example.data.model.LedgerBlock
import kotlinx.coroutines.flow.Flow

@Dao
interface EvidenceDao {
    @androidx.room.Transaction
    @Query("SELECT * FROM incidents WHERE id = :id AND isDecoy = 0 LIMIT 1")
    fun observeSnapshot(id: String): Flow<com.example.data.model.EvidenceSnapshot?>

    @Insert
    suspend fun insertTranscriptionAttempt(attempt: com.example.data.model.TranscriptionAttempt)

    @Update
    suspend fun updateTranscriptionAttempt(attempt: com.example.data.model.TranscriptionAttempt)

    @Query("SELECT * FROM transcription_attempts WHERE id = :id")
    suspend fun getTranscriptionAttempt(id: String): com.example.data.model.TranscriptionAttempt?

    @Query("SELECT * FROM transcription_attempts WHERE incidentId = :id ORDER BY createdAt DESC, rowid DESC LIMIT 1")
    suspend fun getLatestTranscriptionAttempt(id: String): com.example.data.model.TranscriptionAttempt?

    @Query("SELECT * FROM transcription_attempts WHERE incidentId = :id ORDER BY createdAt DESC, rowid DESC LIMIT 1")
    fun observeTranscriptionAttempt(id: String): Flow<com.example.data.model.TranscriptionAttempt?>

    @Query("SELECT * FROM evidence_chunks WHERE incidentId = :id AND chunkIndex = :index LIMIT 1")
    suspend fun getChunk(id: String, index: Int): EvidenceChunk?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertIncident(incident: Incident)

    @Update
    suspend fun updateIncident(incident: Incident)

    @Query("SELECT * FROM incidents WHERE isDecoy = 0 ORDER BY timestamp DESC")
    fun getAllIncidents(): Flow<List<Incident>>

    @Query("SELECT * FROM incidents WHERE isDecoy = 1 ORDER BY timestamp DESC")
    fun getDecoyIncidents(): Flow<List<Incident>>

    @Query("SELECT * FROM incidents WHERE id = :id LIMIT 1")
    suspend fun getIncidentById(id: String): Incident?

    @Query("SELECT * FROM incidents WHERE id = :id LIMIT 1")
    fun getIncidentFlowById(id: String): Flow<Incident?>

    @Query("DELETE FROM incidents WHERE id = :id")
    suspend fun deleteIncident(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChunk(chunk: EvidenceChunk)

    @Query("SELECT * FROM evidence_chunks WHERE incidentId = :incidentId ORDER BY chunkIndex ASC")
    suspend fun getChunksForIncident(incidentId: String): List<EvidenceChunk>

    @Query("SELECT * FROM evidence_chunks WHERE incidentId = :incidentId ORDER BY chunkIndex ASC")
    fun getChunksFlowForIncident(incidentId: String): Flow<List<EvidenceChunk>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: IncidentBookmark)

    @Query("SELECT * FROM incident_bookmarks WHERE incidentId = :incidentId ORDER BY timestampMs ASC")
    suspend fun getBookmarksForIncident(incidentId: String): List<IncidentBookmark>

    @Query("SELECT * FROM incident_bookmarks WHERE incidentId = :incidentId ORDER BY timestampMs ASC")
    fun getBookmarksFlowForIncident(incidentId: String): Flow<List<IncidentBookmark>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBlock(block: LedgerBlock): Long

    @Update
    suspend fun updateBlock(block: LedgerBlock)

    @Query("SELECT * FROM ledger_blocks ORDER BY blockNumber DESC")
    fun getAllLedgerBlocks(): Flow<List<LedgerBlock>>

    @Query("SELECT * FROM ledger_blocks ORDER BY blockNumber ASC")
    suspend fun getLedgerBlocksSnapshot(): List<LedgerBlock>

    @Query("SELECT * FROM incidents WHERE isDecoy = 0 ORDER BY timestamp ASC")
    suspend fun getIncidentsSnapshot(): List<Incident>

    @Query("SELECT * FROM incidents WHERE isSealed = 1 AND isDecoy = 0")
    suspend fun getSealedIncidentsSnapshot(): List<Incident>

    @Query("SELECT * FROM ledger_blocks ORDER BY blockNumber DESC LIMIT 1")
    suspend fun getLatestBlock(): LedgerBlock?

    @Query("SELECT * FROM ledger_blocks WHERE incidentId = :incidentId LIMIT 1")
    suspend fun getBlockForIncident(incidentId: String): LedgerBlock?
}
