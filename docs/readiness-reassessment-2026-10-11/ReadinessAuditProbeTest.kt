package com.example

import android.content.Context
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.crypto.*
import com.example.data.local.EvidenceDatabase
import com.example.data.model.*
import com.example.recorder.VideoChunkRecorder
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/** The shutdown probe now asserts the fix. Other probes retain the original audit evidence. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReadinessAuditProbeTest {

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun timeoutRetainsOwnershipUntilNonCooperativeCaptureActuallyFinishes() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val capture = VideoChunkRecorder(context, { _, _, _ -> }, {}, {})
        val release = CompletableDeferred<Unit>()
        val unfinished = backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { withContext(NonCancellable) { release.await() } }
        val field = VideoChunkRecorder::class.java.getDeclaredField("job").apply { isAccessible = true }
        field.set(capture, unfinished)
        try {
            try { capture.stop(); fail("Expected shutdown failure") } catch (e: IllegalStateException) { assertTrue(e.message!!.contains("unresolved")) }
            assertEquals(45_000, testScheduler.currentTime)
            assertSame(unfinished, field.get(capture))
            assertFalse(unfinished.isCompleted)
            assertFalse(capture.isTerminated)
            try { capture.start("other-session", backgroundScope); fail("Restart must be refused") }
            catch (e: IllegalStateException) { assertTrue(e.message!!.contains("Previous video")) }
            try { capture.stop(); fail("Same shutdown outcome") } catch (_: IllegalStateException) { }
            assertEquals(45_000, testScheduler.currentTime)
            release.complete(Unit); unfinished.join()
            assertTrue(capture.isTerminated)
        } finally { release.complete(Unit); unfinished.cancel() }
    }

    @Test fun independentDeviceLedgersCannotBeCombinedByCurrentRestore() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, EvidenceDatabase::class.java).build()
        val dir = File(context.cacheDir, "audit-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val dao = db.evidenceDao()
            for (id in listOf("device-a", "device-b")) {
                val file = File(dir, "$id.wav").apply { writeBytes(ByteArray(128) { it.toByte() }) }
                val hash = Sha256Util.hashFile(file)
                val chain = Sha256Util.computeChainedHash(Sha256Util.GENESIS_HASH, 0, 128, hash)
                val chunk = EvidenceChunk(id, id, 0, file.path, 128, 100, 1, hash, Sha256Util.GENESIS_HASH, chain, 0.0, 0.0, 0f, 0f)
                val root = MerkleTreeUtil.calculateMerkleRoot(listOf(hash))
                val incident = Incident(id, id, id, 1, "AUDIO", 100, 1, 128, Sha256Util.GENESIS_HASH, chain, root, true)
                var block = LedgerBlock(1, id, id, 2, Sha256Util.GENESIS_HASH, "", root, 1, 128,
                    sealVersion=2, metadataHash=EvidenceSeal.metadataHash(incident, listOf(chunk), emptyList()))
                block = block.copy(blockHash=EvidenceSeal.blockHash(block))
                dao.insertIncident(incident); dao.insertChunk(chunk); dao.insertBlock(block)
                assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
            }
            val result = LedgerVerifier(dao).verifyAllLedgers(dao.getLedgerBlocksSnapshot())
            assertTrue(result is IntegrityResult.Tampered)
            assertTrue((result as IntegrityResult.Tampered).reason.contains("no ledger block"))
        } finally { db.close(); dir.deleteRecursively() }
    }

    @Test fun transcriptExportInstrumentationFixtureIsOutsideProviderRoots() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "script-export-verification.txt")
        try {
            FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
            fail("Current transcript test fixture should fail provider root validation")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message, e.message.orEmpty().contains("Failed to find configured root"))
        }
    }
}
