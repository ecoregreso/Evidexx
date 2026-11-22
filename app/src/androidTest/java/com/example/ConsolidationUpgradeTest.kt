package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.crypto.*
import com.example.data.model.*
import com.example.security.EvidenceFiles
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Seed only the disposable emulator BEFORE an in-place update; PreservationTest checks AFTER. */
@RunWith(AndroidJUnit4::class)
class ConsolidationUpgradeTest {
    @Test fun seedPrivateUpgradeFixtures(): Unit = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("consolidationDisposable") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.MODEL.contains("sdk"))
        prepareTestVault(context)
        val app = context.applicationContext as EviddexApplication
        val dao = app.database.evidenceDao()
        val records = JSONArray(); val files = JSONArray()
        for (version in listOf(1, 2, 0)) {
            val id = "consolidation-fixture-${UUID.randomUUID()}"
            val file = File(context.filesDir, "vault/$id/audio_chunk_0.wav").apply {
                parentFile!!.mkdirs(); writeBytes(ByteArray(2048) { (it % 101).toByte() })
            }
            val hash = Sha256Util.hashFile(file); val size = file.length()
            val chained = Sha256Util.computeChainedHash(Sha256Util.GENESIS_HASH, 0, size, hash)
            val root = MerkleTreeUtil.calculateMerkleRoot(listOf(hash))
            val incident = Incident(id, "UPGRADE-$version", "Synthetic preservation fixture V$version", System.currentTimeMillis(), "AUDIO", 1000, 1, size,
                Sha256Util.GENESIS_HASH, chained, root, version != 0, transcript = "Synthetic original transcript V$version")
            val chunk = EvidenceChunk("$id:0", id, 0, file.absolutePath, size, 1000, incident.timestamp, hash, Sha256Util.GENESIS_HASH, chained, 0.0, 0.0, 0f, 0f)
            EvidenceFiles.protect(file)
            dao.insertIncident(incident); dao.insertChunk(chunk)
            val row = JSONObject().put("id", id).put("sealed", if (version == 0) 0 else 1)
                .put("transcriptSha256", Sha256Util.hashString(incident.transcript))
                .put("metadataHash", EvidenceSeal.metadataHash(incident, listOf(chunk), emptyList()))
            if (version != 0) {
                val previous = dao.getLatestBlock()?.blockHash ?: Sha256Util.GENESIS_HASH
                val block = LedgerBlock(incidentId = id, caseNumber = incident.caseNumber, timestamp = incident.timestamp, prevBlockHash = previous,
                    blockHash = "", merkleRoot = root, chunkCount = 1, byteSize = size, sealVersion = version,
                    metadataHash = if (version == 2) EvidenceSeal.metadataHash(incident, listOf(chunk), emptyList()) else "")
                val sealed = block.copy(blockHash = EvidenceSeal.blockHash(block))
                val number = dao.insertBlock(sealed)
                row.put("blockHash", sealed.blockHash).put("blockNumber", number)
                assertTrue(LedgerVerifier(dao).verifyIncident(sealed.copy(blockNumber = number)) is IntegrityResult.Valid)
            }
            records.put(row); files.put(JSONObject().put("path", file.absolutePath).put("size", size).put("sha256", hash))
        }
        File(context.filesDir, "preservation-baseline.json").writeText(JSONObject().put("records", records).put("files", files).toString())
        println("UPGRADE BASELINE: V1, V2 and unsealed synthetic records created without changing any existing records.")
    }
}
