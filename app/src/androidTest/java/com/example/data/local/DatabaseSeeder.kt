package com.example.data.local

import android.content.Context
import com.example.crypto.MerkleTreeUtil
import com.example.crypto.Sha256Util
import com.example.data.model.EvidenceChunk
import com.example.data.model.Incident
import com.example.data.model.IncidentBookmark
import com.example.data.model.LedgerBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

object DatabaseSeeder {

    suspend fun seedIfEmpty(context: Context, dao: EvidenceDao) = withContext(Dispatchers.IO) {
        val latestBlock = dao.getLatestBlock()
        if (latestBlock != null) return@withContext

        val now = System.currentTimeMillis()
        val incidentId1 = UUID.randomUUID().toString()
        val caseNumber1 = "EVD-20261008-114210"

        // Mock Chunk files
        val vaultDir1 = File(context.filesDir, "vault/$incidentId1").apply { mkdirs() }
        val chunk1File = File(vaultDir1, "audio_chunk_0.wav").apply { writeBytes(ByteArray(1024) { 0x42 }) }
        val chunk2File = File(vaultDir1, "audio_chunk_1.wav").apply { writeBytes(ByteArray(1024) { 0x43 }) }
        val chunk3File = File(vaultDir1, "audio_chunk_2.wav").apply { writeBytes(ByteArray(1024) { 0x44 }) }

        val hash1 = Sha256Util.hashFile(chunk1File)
        val chain1 = Sha256Util.computeChainedHash(Sha256Util.GENESIS_HASH, 0, chunk1File.length(), hash1)

        val hash2 = Sha256Util.hashFile(chunk2File)
        val chain2 = Sha256Util.computeChainedHash(chain1, 1, chunk2File.length(), hash2)

        val hash3 = Sha256Util.hashFile(chunk3File)
        val chain3 = Sha256Util.computeChainedHash(chain2, 2, chunk3File.length(), hash3)

        val b1Hash = Sha256Util.hashString("$incidentId1:12000:Officer Identification:Badge #4492 requested:37.7749:-122.4194")
        val b2Hash = Sha256Util.hashString("$incidentId1:34000:Verbal Directive:Requested registration:37.7749:-122.4194")

        val merkleRoot1 = MerkleTreeUtil.calculateMerkleRoot(listOf(hash1, hash2, hash3, b1Hash, b2Hash))

        val incident1 = Incident(
            id = incidentId1,
            caseNumber = caseNumber1,
            title = "Traffic Stop Documentation - Hwy 101 Mile 14",
            timestamp = now - 3600_000 * 4,
            mediaType = "AUDIO",
            durationMs = 45_000L,
            totalChunks = 3,
            totalSizeBytes = 3072L,
            genesisHash = Sha256Util.GENESIS_HASH,
            finalChainHash = chain3,
            merkleRoot = merkleRoot1,
            isSealed = true,
            isTampered = false,
            latitude = 37.774929,
            longitude = -122.419416,
            altitude = 18.4,
            locationDescription = "US-101 N near Exit 433B, San Francisco, CA",
            officerOrSubjectInfo = "Officer J. Miller (Badge #4492), Patrol Cruiser #12",
            transcript = "Audio stream initiated at 2026-10-08T07:42:10.120Z.\n[+00:12] BOOKMARK: Officer Identification - Officer Miller approached driver side window.\n[+00:22] Officer Miller requested driver's license and vehicle registration.\n[+00:34] BOOKMARK: Verbal Directive - Civilian informed officer recording is active pursuant to constitutional rights.\n[+00:41] Officer acknowledged recording, verified paperwork, and returned credentials.\n[+00:45] Session ceased. Merkle seal calculated.",
            aiExecutiveSummary = "EXECUTIVE SUMMARY: Complete, unbroken civilian traffic encounter recording authenticated under SHA-256 rolling hash chaining. The subject officer identified as J. Miller (Badge #4492). Physical telemetry establishes stationary vehicle positioning at GPS 37.7749, -122.4194 throughout the 45-second exchange. Zero physical force detected (peak acceleration 1.02 g).",
            aiTimeline = "[T+00:00] Initiated rolling chain.\n[T+00:12] Officer contact.\n[T+00:22] Request for identification.\n[T+00:34] First Amendment recording notice acknowledged.\n[T+00:45] Professional disengagement.",
            aiInconsistencies = "No verbal or physical inconsistencies detected. Telemetry acceleration remains within standard baseline of idling vehicle.",
            aiSuggestedQuestions = "1. 'Officer Miller, can you confirm you were on active patrol in Cruiser #12 at 07:42 UTC?'\n2. 'Does this recording accurately reflect your statements regarding the reason for the stop?'"
        )
        dao.insertIncident(incident1)

        dao.insertChunk(EvidenceChunk(UUID.randomUUID().toString(), incidentId1, 0, chunk1File.absolutePath, 1024, 15000, now - 3600_000 * 4, hash1, Sha256Util.GENESIS_HASH, chain1, 37.7749, -122.4194, 1.01f, 182f))
        dao.insertChunk(EvidenceChunk(UUID.randomUUID().toString(), incidentId1, 1, chunk2File.absolutePath, 1024, 15000, now - 3600_000 * 4 + 15000, hash2, chain1, chain2, 37.7749, -122.4194, 1.02f, 183f))
        dao.insertChunk(EvidenceChunk(UUID.randomUUID().toString(), incidentId1, 2, chunk3File.absolutePath, 1024, 15000, now - 3600_000 * 4 + 30000, hash3, chain2, chain3, 37.7749, -122.4194, 1.00f, 182f))

        dao.insertBookmark(IncidentBookmark(UUID.randomUUID().toString(), incidentId1, now - 3600_000 * 4 + 12000, 12000, "Officer Identification", "Badge #4492 confirmed", 37.7749, -122.4194, b1Hash))
        dao.insertBookmark(IncidentBookmark(UUID.randomUUID().toString(), incidentId1, now - 3600_000 * 4 + 34000, 34000, "Verbal Directive", "Informed officer recording is active", 37.7749, -122.4194, b2Hash))

        val block1Hash = Sha256Util.hashString("${Sha256Util.GENESIS_HASH}:$incidentId1:$caseNumber1:$merkleRoot1:3072:3")
        dao.insertBlock(
            LedgerBlock(
                blockNumber = 1,
                incidentId = incidentId1,
                caseNumber = caseNumber1,
                timestamp = now - 3600_000 * 4 + 45000,
                prevBlockHash = Sha256Util.GENESIS_HASH,
                blockHash = block1Hash,
                merkleRoot = merkleRoot1,
                chunkCount = 3,
                byteSize = 3072,
                isVerified = true,
                verificationTimestamp = now
            )
        )

        // Case 2: Civil Witness Documentation
        val incidentId2 = UUID.randomUUID().toString()
        val caseNumber2 = "EVD-20261005-091522"
        val vaultDir2 = File(context.filesDir, "vault/$incidentId2").apply { mkdirs() }
        val chunk2_1 = File(vaultDir2, "audio_chunk_0.wav").apply { writeBytes(ByteArray(2048) { 0x55 }) }
        val chunk2_2 = File(vaultDir2, "audio_chunk_1.wav").apply { writeBytes(ByteArray(2048) { 0x56 }) }

        val h2_1 = Sha256Util.hashFile(chunk2_1)
        val c2_1 = Sha256Util.computeChainedHash(block1Hash, 0, chunk2_1.length(), h2_1)
        val h2_2 = Sha256Util.hashFile(chunk2_2)
        val c2_2 = Sha256Util.computeChainedHash(c2_1, 1, chunk2_2.length(), h2_2)

        val bmHash2 = Sha256Util.hashString("$incidentId2:15000:Public Rally Observation:City Hall Steps:37.7792:-122.4191")
        val merkleRoot2 = MerkleTreeUtil.calculateMerkleRoot(listOf(h2_1, h2_2, bmHash2))

        val incident2 = Incident(
            id = incidentId2,
            caseNumber = caseNumber2,
            title = "Civil Witness Assembly - Civic Center Plaza",
            timestamp = now - 3600_000 * 72,
            mediaType = "AUDIO",
            durationMs = 60_000L,
            totalChunks = 2,
            totalSizeBytes = 4096L,
            genesisHash = block1Hash,
            finalChainHash = c2_2,
            merkleRoot = merkleRoot2,
            isSealed = true,
            isTampered = false,
            latitude = 37.779243,
            longitude = -122.419142,
            altitude = 16.2,
            locationDescription = "Civic Center Plaza Steps, San Francisco, CA",
            officerOrSubjectInfo = "Security Detail & Public Assembly Participants",
            transcript = "Public forum witness recording.\n[+00:15] BOOKMARK: Public Rally Observation - Orderly gathering at Civic Center steps.\n[+00:45] Speeches concluded without incident. Surroundings verified peaceful.",
            aiExecutiveSummary = "EXECUTIVE SUMMARY: Observational documentation of public gathering. Audio decibel spectrum within normal ambient crowd parameters (45-68 dB). No physical confrontations recorded.",
            aiTimeline = "[T+00:00] Commenced recording.\n[T+00:15] Documented assembly.\n[T+00:60] Completed log.",
            aiInconsistencies = "Zero discrepancies. Sensor accelerometer shows steady handheld recording.",
            aiSuggestedQuestions = "1. 'Can the security supervisor confirm civilian observers maintained lawful perimeter?'"
        )
        dao.insertIncident(incident2)
        dao.insertChunk(EvidenceChunk(UUID.randomUUID().toString(), incidentId2, 0, chunk2_1.absolutePath, 2048, 30000, now - 3600_000 * 72, h2_1, block1Hash, c2_1, 37.7792, -122.4191, 1.00f, 90f))
        dao.insertChunk(EvidenceChunk(UUID.randomUUID().toString(), incidentId2, 1, chunk2_2.absolutePath, 2048, 30000, now - 3600_000 * 72 + 30000, h2_2, c2_1, c2_2, 37.7792, -122.4191, 1.01f, 92f))
        dao.insertBookmark(IncidentBookmark(UUID.randomUUID().toString(), incidentId2, now - 3600_000 * 72 + 15000, 15000, "Public Rally Observation", "Orderly peaceful gathering", 37.7792, -122.4191, bmHash2))

        val block2Hash = Sha256Util.hashString("$block1Hash:$incidentId2:$caseNumber2:$merkleRoot2:4096:2")
        dao.insertBlock(
            LedgerBlock(
                blockNumber = 2,
                incidentId = incidentId2,
                caseNumber = caseNumber2,
                timestamp = now - 3600_000 * 72 + 60000,
                prevBlockHash = block1Hash,
                blockHash = block2Hash,
                merkleRoot = merkleRoot2,
                chunkCount = 2,
                byteSize = 4096,
                isVerified = true,
                verificationTimestamp = now
            )
        )
    }
}
