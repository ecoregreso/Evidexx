package com.example

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.security.VaultSession
import com.example.data.model.Incident
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProductionSecurityTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private val app get()=context.applicationContext as EviddexApplication
    private var activity:MainActivity?=null
    @Before fun setup() {
        Assume.assumeTrue("Dedicated disposable emulator only",InstrumentationRegistry.getArguments().getString("productionVerification")=="true")
        prepareTestVault(context);app.vaultAccess.lock()
        activity=instrumentation.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        compose.waitForIdle()
    }
    @After fun finish() { instrumentation.runOnMainSync { activity?.finish() } }
    private fun unlock(pin:String="654321") {
        compose.onNodeWithTag("vault_unlock_pin").performTextReplacement(pin)
        compose.onNodeWithTag("vault_unlock_confirm").performClick()
        compose.waitUntil(60000) { app.vaultAccess.session.value != VaultSession.LOCKED }
        compose.waitForIdle()
    }
    private fun navigate(tab:String) { compose.onNodeWithTag("navigation_menu").performClick();compose.onNodeWithTag("nav_tab_$tab").performClick() }
    @Test fun lockedRoutesBackgroundAndDuressCannotExposeRealEvidence() = runBlocking {
        val id="security-probe-${System.nanoTime()}"
        app.database.evidenceDao().insertIncident(Incident(id,"TEST","PRIVATE TEST RECORD",1,"AUDIO",0,0,0,"g","f","",false,transcript="Private test script"))
        try {
            compose.onNodeWithText("Evidence Vault is locked").assertExists()
            compose.onNodeWithTag("assistant_shortcut").assertDoesNotExist()
            compose.onNodeWithTag("navigation_menu").assertDoesNotExist()
            unlock();navigate("vault")
            compose.onNodeWithTag("vault_search_field").performTextInput("PRIVATE TEST RECORD")
            compose.onNodeWithTag("vault_record_$id").assertExists()
            compose.onNodeWithTag("lock_vault_button").performClick()
            compose.onNodeWithTag("assistant_shortcut").assertDoesNotExist()
            compose.onNodeWithText("PRIVATE TEST RECORD").assertDoesNotExist()
            unlock();navigate("analyst")
            compose.onNodeWithText("ACTIVE EVIDENCE TARGET").assertExists()
            instrumentation.runOnMainSync { activity!!.moveTaskToBack(true) }
            compose.waitUntil(10000) { app.vaultAccess.session.value==VaultSession.LOCKED }
            // Bring the existing task forward. startActivitySync waits for creation and
            // times out when Android correctly resumes the existing activity instead.
            instrumentation.runOnMainSync { context.startActivity(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
            compose.waitUntil(10000) { activity!!.lifecycle.currentState==androidx.lifecycle.Lifecycle.State.RESUMED }
            compose.waitForIdle();compose.onNodeWithText("ACTIVE EVIDENCE TARGET").assertDoesNotExist()
            unlock("987654")
            compose.onNodeWithText("PRIVATE TEST RECORD").assertDoesNotExist()
            compose.onNodeWithTag("assistant_shortcut").assertDoesNotExist()
            compose.onNodeWithTag("navigation_menu").assertDoesNotExist()
        } finally { app.database.evidenceDao().deleteIncident(id) }
    }
    @Test fun reportPaginatesCompleteBilingualScript() {
        val script=(1..250).joinToString("\n") { "Line $it — Español: ¿Qué ocurrió? English speech continues." }
        val i=Incident("report","TEST","Pagination test",1,"AUDIO",0,0,0,"g","f","",false,transcript=script)
        val f=com.example.pdf.LegalPdfGenerator(context).generateLegalDossier(i,emptyList(),emptyList(),false)
        try {
            android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(f,android.os.ParcelFileDescriptor.MODE_READ_ONLY)).use { assertTrue(it.pageCount>=5) }
            val target=java.io.File(context.getExternalFilesDir(null),"production-report.pdf");f.copyTo(target,true)
        } finally { f.delete() }
    }
}
