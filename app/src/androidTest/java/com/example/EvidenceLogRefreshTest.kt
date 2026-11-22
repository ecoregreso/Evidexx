package com.example

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.model.Incident
import com.example.ui.vault.EvidenceDetailScreen
import kotlinx.coroutines.*
import org.junit.*
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class EvidenceLogRefreshTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun openRecordUpdatesWhenSpeechIsSavedAndLogCanBeSearched(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val dao = (context.applicationContext as EviddexApplication).database.evidenceDao()
        val id = UUID.randomUUID().toString()
        val record = Incident(id, "UI-REFRESH-TEST", "Live detail refresh test", System.currentTimeMillis(), "AUDIO", 0, 0, 0, "", "", "", false,
            transcript = "Audio stream initiated.\nMachine transcript: English/Spanish, offline.")
        dao.insertIncident(record)
        prepareTestVault(context)
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            instrumentation.runOnMainSync { activity.setContent { EvidenceDetailScreen(id, {}, {}) } }
            compose.waitUntil(10000) { compose.onAllNodesWithTag("transcript_script").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("transcript_script").assertTextEquals(record.transcript)
            val saved = record.transcript + "\n[+00:02.500–+00:04.000] Speaker 1 (estimated): \"Texto guardado en español\" [language=es; confidence=unavailable]"
            dao.updateIncident(record.copy(transcript = saved))
            compose.waitUntil(10000) { compose.onAllNodesWithText(saved).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("transcript_script").assertTextEquals(saved)
            compose.onNodeWithTag("evidence_log_summary").assertTextContains("1 speech entries", substring = true)
            compose.onNodeWithTag("evidence_log_search").performScrollTo().performTextInput("guardado")
            compose.onNodeWithText("Texto guardado en español").assertExists()
            compose.onNodeWithTag("local_media_status").assertTextEquals("No completed media segments saved yet.")
        } finally {
            instrumentation.runOnMainSync { activity.finish() }; dao.deleteIncident(id)
        }
    }
}
