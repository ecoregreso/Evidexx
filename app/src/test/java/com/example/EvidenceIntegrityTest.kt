package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.crypto.*
import com.example.data.local.EvidenceDatabase
import com.example.data.model.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class EvidenceIntegrityTest {
    private lateinit var db: EvidenceDatabase
    private lateinit var incident: Incident
    private lateinit var chunks: List<EvidenceChunk>
    private lateinit var bookmark: IncidentBookmark
    private lateinit var block: LedgerBlock
    private lateinit var dir: File

    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, EvidenceDatabase::class.java).build()
        dir = File(context.cacheDir, UUID.randomUUID().toString()).apply { mkdirs() }
        val id = UUID.randomUUID().toString()
        var previous = Sha256Util.GENESIS_HASH
        chunks = (0..1).map { index ->
            val file = File(dir, "$index.wav").apply { writeBytes(ByteArray(128) { (it + index).toByte() }) }
            val hash = Sha256Util.hashFile(file)
            val chain = Sha256Util.computeChainedHash(previous, index, file.length(), hash)
            EvidenceChunk("$id-$index", id, index, file.path, file.length(), 100, 1000L + index,
                hash, previous, chain, 1.0, 2.0, 1f, 90f).also { previous = chain }
        }
        bookmark = IncidentBookmark("bm-$id", id, 1050, 50, "Marker", "Notes", 1.0, 2.0)
        bookmark = bookmark.copy(bookmarkHash = EvidenceSeal.bookmarkHash(bookmark, 2))
        val root = MerkleTreeUtil.calculateMerkleRoot(chunks.map { it.chunkContentHash } + bookmark.bookmarkHash)
        incident = Incident(id, "CASE-1", "Recorded evidence", 1000, "AUDIO", 200, 2, 256,
            Sha256Util.GENESIS_HASH, previous, root, true, transcript = "Original transcript")
        block = LedgerBlock(1, id, incident.caseNumber, 1200, Sha256Util.GENESIS_HASH, "", root, 2, 256,
            sealVersion = 2, metadataHash = EvidenceSeal.metadataHash(incident, chunks, listOf(bookmark)))
        block = block.copy(blockHash = EvidenceSeal.blockHash(block))
        val dao = db.evidenceDao()
        dao.insertIncident(incident)
        chunks.forEach { dao.insertChunk(it) }
        dao.insertBookmark(bookmark)
        dao.insertBlock(block)
        Unit
    }

    @After fun cleanup() { db.close(); dir.deleteRecursively() }
    private suspend fun result() = LedgerVerifier(db.evidenceDao()).verifyAllLedgers(db.evidenceDao().getLedgerBlocksSnapshot())
    private suspend fun rejected(fragment: String) {
        val result = result()
        assertTrue("Expected failure, got $result", result is IntegrityResult.Tampered)
        assertTrue((result as IntegrityResult.Tampered).reason, result.reason.contains(fragment, ignoreCase = true))
    }

    @Test fun validSealVerifiesAllChunks() = runBlocking {
        val result = result() as IntegrityResult.Valid
        assertEquals(2, result.totalChunksVerified)
        assertEquals(0, result.legacyBlocks)
    }
    @Test fun missingMediaFails() = runBlocking { File(chunks[0].filePath).delete(); rejected("missing") }
    @Test fun emptyMediaFails() = runBlocking { File(chunks[0].filePath).writeBytes(byteArrayOf()); rejected("size") }
    @Test fun changedMediaFails() = runBlocking {
        File(chunks[0].filePath).writeBytes(ByteArray(128) { 9 }); rejected("media hash")
    }
    @Test fun missingIncidentFails() = runBlocking { db.evidenceDao().deleteIncident(incident.id); rejected("incident is missing") }
    @Test fun missingChunkFails() = runBlocking {
        db.openHelper.writableDatabase.execSQL("DELETE FROM evidence_chunks WHERE chunkIndex = 0"); rejected("count")
    }
    @Test fun reorderedChunkFails() = runBlocking {
        db.evidenceDao().insertChunk(chunks[0].copy(chunkIndex = 3)); rejected("sequence")
    }
    @Test fun modifiedRollingHashFails() = runBlocking {
        db.evidenceDao().insertChunk(chunks[0].copy(chainedHash = "forged")); rejected("rolling")
    }
    @Test fun modifiedFinalHashFails() = runBlocking {
        db.evidenceDao().updateIncident(incident.copy(finalChainHash = "forged")); rejected("final rolling")
    }
    @Test fun modifiedBookmarkFails() = runBlocking {
        db.evidenceDao().insertBookmark(bookmark.copy(notes = "edited")); rejected("bookmark")
    }
    @Test fun deletedBookmarkFails() = runBlocking {
        db.openHelper.writableDatabase.execSQL("DELETE FROM incident_bookmarks"); rejected("merkle")
    }
    @Test fun modifiedTranscriptFails() = runBlocking {
        db.evidenceDao().updateIncident(incident.copy(transcript = "edited")); rejected("metadata")
    }
    @Test fun modifiedTelemetryFails() = runBlocking {
        db.evidenceDao().insertChunk(chunks[0].copy(latitude = 99.0)); rejected("metadata")
    }
    @Test fun modifiedBlockFails() = runBlocking {
        db.evidenceDao().updateBlock(block.copy(timestamp = 9000)); rejected("block hash")
    }
    @Test fun invalidGenesisLinkFails() = runBlocking {
        db.evidenceDao().updateBlock(block.copy(prevBlockHash = "forged")); rejected("previous ledger")
    }
    @Test fun deletedLedgerFails() = runBlocking {
        db.openHelper.writableDatabase.execSQL("DELETE FROM ledger_blocks"); rejected("no ledger")
    }
    @Test fun blankMerkleRootFails() = runBlocking {
        db.evidenceDao().updateIncident(incident.copy(merkleRoot = "")); rejected("merkle")
    }
    @Test fun unsealedIncidentFails() = runBlocking {
        db.evidenceDao().updateIncident(incident.copy(isSealed = false)); rejected("not sealed")
    }
    @Test fun missingFirstLedgerBlockFails() = runBlocking {
        db.openHelper.writableDatabase.execSQL("DELETE FROM ledger_blocks")
        db.evidenceDao().insertBlock(block.copy(blockNumber = 2))
        rejected("missing")
    }
    @Test fun validLegacySealRemainsReadableAndReportsCoverage() = runBlocking {
        val legacyBookmark = bookmark.copy(bookmarkHash = EvidenceSeal.bookmarkHash(bookmark, 1))
        db.evidenceDao().insertBookmark(legacyBookmark)
        val root = MerkleTreeUtil.calculateMerkleRoot(chunks.map { it.chunkContentHash } + legacyBookmark.bookmarkHash)
        db.evidenceDao().updateIncident(incident.copy(merkleRoot = root))
        var legacy = block.copy(sealVersion = 1, metadataHash = "", merkleRoot = root)
        legacy = legacy.copy(blockHash = EvidenceSeal.blockHash(legacy))
        db.evidenceDao().updateBlock(legacy)
        val result = result() as IntegrityResult.Valid
        assertEquals(1, result.legacyBlocks)
    }
}
