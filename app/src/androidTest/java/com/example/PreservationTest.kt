package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.crypto.Sha256Util
import com.example.security.EvidenceFiles
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

/** Read-only preservation check. Does not set credentials, seed data, sign in, or delete records. */
@RunWith(AndroidJUnit4::class)
class PreservationTest {
    @Test fun originalRecordingsTranscriptsAndSealsRemainUnchanged():Unit = runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val file=File(context.filesDir,"preservation-baseline.json")
        org.junit.Assume.assumeTrue("Requires a private pre-update inventory",file.exists())
        val app=context.applicationContext as EviddexApplication
        withTimeout(120000) { app.storageState.first { it==null || it.startsWith("Storage remains locked:") } }
        assertNull(app.storageState.value)
        val baseline=JSONObject(file.readText());val records=baseline.getJSONArray("records");val files=baseline.getJSONArray("files")
        for(n in 0 until records.length()) {
            val expected=records.getJSONObject(n)
            val actual=checkNotNull(app.database.evidenceDao().getIncidentById(expected.getString("id")))
            assertEquals(expected.getInt("sealed")==1,actual.isSealed)
            assertEquals(expected.getString("transcriptSha256"),Sha256Util.hashString(actual.transcript))
            if(expected.has("metadataHash"))assertEquals(expected.getString("metadataHash"),com.example.crypto.EvidenceSeal.metadataHash(actual,app.database.evidenceDao().getChunksForIncident(actual.id),app.database.evidenceDao().getBookmarksForIncident(actual.id)))
            if(expected.has("blockHash")) { val block=app.database.evidenceDao().getBlockForIncident(actual.id);assertEquals(expected.getString("blockHash"),block?.blockHash ?: "");assertEquals(expected.getLong("blockNumber"),block?.blockNumber ?: 0L) }
        }
        for(n in 0 until files.length()) {
            val expected=files.getJSONObject(n);val media=File(expected.getString("path"))
            assertTrue(media.isFile);assertTrue(EvidenceFiles.encrypted(media))
            assertEquals(expected.getLong("size"),EvidenceFiles.length(media));assertEquals(expected.getString("sha256"),Sha256Util.hashFile(media))
        }
        println("PRESERVED: ${records.length()} original records and ${files.length()} original media files; original transcript and media SHA-256 values unchanged.")
    }
}
