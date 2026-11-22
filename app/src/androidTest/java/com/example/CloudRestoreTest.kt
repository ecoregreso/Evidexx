package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cloud.*
import com.example.crypto.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class CloudRestoreTest {
    @Test fun restoreToEmptyDevicePreservesMediaAndRefusesOverwrite():Unit = runBlocking {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("cloudRestore")=="true")
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        prepareTestVault(context)
        val app=context.applicationContext as EviddexApplication
        assertTrue(app.database.evidenceDao().getIncidentsSnapshot().isEmpty())
        val account=JSONObject(File(context.filesDir,"cloud-test.json").readText())
        EvidenceCloudBackup.auth(context).signInWithEmailAndPassword(account.getString("email"),account.getString("password")).awaitCloud()
        val count=CloudVaultRestore.restore(context)
        assertTrue(count>0)
        val dao=app.database.evidenceDao()
        assertTrue(LedgerVerifier(dao).verifyAllLedgers(dao.getLedgerBlocksSnapshot()) is IntegrityResult.Valid)
        assertTrue(dao.getIncidentsSnapshot().any { it.transcript.contains("wizard",true) })
        assertTrue(dao.getIncidentsSnapshot().any { it.transcript.contains("quijote",true) || it.transcript.contains("caballero",true) })
        assertTrue(runCatching { CloudVaultRestore.restore(context) }.isFailure)
        assertEquals(count,dao.getIncidentsSnapshot().size)
    }
}
