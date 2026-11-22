package com.example

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DesktopParityTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val app get() = context.applicationContext as EviddexApplication
    private var activity: MainActivity? = null

    @Before fun setup() {
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        runBlocking { com.example.data.local.DatabaseSeeder.seedIfEmpty(context, app.database.evidenceDao()) }
        prepareTestVault(context)
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        compose.waitForIdle()
        runBlocking { withTimeout(10000) { while (app.database.evidenceDao().getLedgerBlocksSnapshot().size < 2) delay(25) } }
    }
    @After fun cleanup() {
        runBlocking { withTimeout(120000) { app.recorderEngine.stopAndSeal().join() } }
        shell("wm size reset"); shell("wm density reset")
        instrumentation.runOnMainSync { activity?.finish() }
        compose.mainClock.autoAdvance = true
    }
    private fun shell(command: String) { instrumentation.uiAutomation.executeShellCommand(command).use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() } }
    private fun screenshot(name: String) {
        compose.waitForIdle()
        val directory = File(context.getExternalFilesDir(null), "verification").apply { mkdirs() }
        instrumentation.uiAutomation.takeScreenshot().let { bitmap ->
            File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
    private fun navigate(screen: String) {
        compose.onNodeWithTag("navigation_menu").performClick()
        compose.onNodeWithTag("nav_tab_$screen").performClick()
        compose.waitForIdle()
    }

    private fun liveClick(tag: String) = compose.clickLiveNode(tag)
    private fun awaitPlayback(description: String) {
        compose.waitUntil(5000) {
            compose.mainClock.advanceTimeBy(64)
            compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun desktopNavigationSearchFiltersLockAndAssistantWorkOnPhoneAndTablet() {
        compose.onNodeWithTag("home_video_capture").assertExists()
        screenshot("home-phone")
        assertFalse(app.recorderEngine.status.value.isRecording)
        navigate("recorder")
        compose.onNodeWithText("Evidence Capture Console").assertIsDisplayed()
        screenshot("recorder-phone")
        navigate("vault")
        compose.onNodeWithTag("vault_search_field").performTextInput("driver's license")
        compose.onNodeWithText("Traffic Stop Documentation - Hwy 101 Mile 14").assertExists()
        compose.onNodeWithTag("vault_search_field").performTextReplacement("no-matching-record-123")
        compose.onNodeWithText("No matching evidence records").assertIsDisplayed()
        compose.onNodeWithTag("vault_search_field").performTextClearance()
        shell("input keyevent KEYCODE_BACK")
        compose.waitForIdle()
        compose.onNodeWithTag("vault_filter_transcripts").performScrollTo().performClick().assertIsSelected()
        compose.onNode(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.ScrollToIndex))
            .performScrollToNode(hasText("Traffic Stop Documentation - Hwy 101 Mile 14"))
        compose.onNodeWithText("Traffic Stop Documentation - Hwy 101 Mile 14").assertExists()
        screenshot("vault-phone")
        compose.onNodeWithTag("lock_vault_button").performClick()
        compose.onNodeWithText("Evidence Vault is locked").assertIsDisplayed()
        compose.onNodeWithTag("vault_unlock_pin").performTextInput("0000")
        compose.onNodeWithTag("vault_unlock_confirm").performClick()
        compose.onNodeWithText("Incorrect PIN").assertIsDisplayed()
        compose.onNodeWithTag("vault_unlock_pin").performTextReplacement("654321")
        compose.onNodeWithTag("vault_unlock_confirm").performClick()
        compose.onNodeWithTag("vault_search_field").assertIsDisplayed()
        navigate("ledger")
        compose.onNodeWithTag("verify_chain_button").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("TAMPER DETECTED IN BLOCK #1").fetchSemanticsNodes().isNotEmpty() }
        screenshot("ledger-phone")
        navigate("settings")
        compose.onNodeWithText("Settings", useUnmergedTree = true).assertExists()
        screenshot("settings-phone")
        compose.onNodeWithTag("assistant_shortcut").performClick()
        assertTrue(compose.onAllNodesWithText("Forensic Assistant", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        screenshot("assistant-phone")
        compose.onNodeWithTag("close_assistant").performClick()
        navigate("home")
        shell("wm size 1920x1200"); shell("wm density 200")
        compose.waitUntil(10000) { context.resources.configuration.screenWidthDp >= 840 }
        screenshot("home-tablet")
        navigate("vault")
        compose.onNodeWithTag("vault_search_field").performTextInput("driver's license")
        shell("input keyevent KEYCODE_BACK")
        compose.waitForIdle()
        compose.onNodeWithText("Traffic Stop Documentation - Hwy 101 Mile 14").performClick()
        compose.onNodeWithTag("vault_search_field").assertIsDisplayed()
        compose.onNodeWithTag("verify_record_integrity").assertExists()
        screenshot("vault-tablet")
    }

    @Test fun homeQuickCaptureSealsAndPlaysTheWholeProgressiveRecording() = runBlocking {
        val previousId = app.recorderEngine.status.value.incidentId
        compose.onNodeWithTag("home_audio_capture").performScrollTo().performClick()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(64)
        compose.onNodeWithText("Evidence Capture Console").assertExists()
        try { withTimeout(15000) { app.recorderEngine.status.first { it.isRecording && it.incidentId != previousId && it.chunkCount >= 1 } } }
        catch (error: Exception) { screenshot("quick-capture-failure"); throw AssertionError("Quick capture status: ${app.recorderEngine.status.value}", error) }
        val id = app.recorderEngine.status.value.incidentId
        // Real-time telemetry keeps changing. Control Compose frames while the real recorder keeps running.
        compose.mainClock.autoAdvance = false
        liveClick("bookmark_moment_button")
        compose.onNodeWithText("SEAL BOOKMARK").performClick()
        compose.mainClock.advanceTimeBy(64)
        withTimeout(5000) { app.recorderEngine.status.first { it.bookmarkCount > 0 } }
        delay(700)
        liveClick("stop_recording_button")
        withTimeout(120000) { app.recorderEngine.status.first { !it.isRecording && !it.isFinalizing } }
        compose.mainClock.advanceTimeBy(64)
        compose.mainClock.autoAdvance = true
        compose.waitUntil(5000) { compose.onAllNodesWithText("VIEW IN VAULT").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("VIEW IN VAULT").performClick()
        val dao = app.database.evidenceDao()
        val chunks = dao.getChunksForIncident(id)
        assertTrue(chunks.size >= 2)
        assertTrue(LedgerVerifier(dao).verifyIncident(dao.getBlockForIncident(id)!!) is IntegrityResult.Valid)
        val archive = com.example.export.EvidencePackageExporter(context).create(dao.getIncidentById(id)!!, chunks,
            dao.getBookmarksForIncident(id), dao.getBlockForIncident(id), true)
        java.util.zip.ZipFile(archive).use { zip ->
            val manifest = org.json.JSONObject(zip.getInputStream(zip.getEntry("manifest.json")).reader().readText())
            assertEquals("passed", manifest.getString("localIntegrityCheck"))
            assertEquals(id, manifest.getString("incidentId"))
            assertEquals(chunks.size, manifest.getJSONArray("chunks").length())
            chunks.forEach { chunk ->
                val bytes = zip.getInputStream(zip.getEntry("media/chunk_${chunk.chunkIndex}.wav")).readBytes()
                assertArrayEquals(com.example.security.EvidenceFiles.bytes(File(chunk.filePath)), bytes)
            }
        }

        compose.onNodeWithTag("verify_record_integrity").performScrollTo().performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("Local integrity check passed").fetchSemanticsNodes().isNotEmpty() }
        screenshot("verified-record-phone")
        compose.mainClock.autoAdvance = false
        liveClick("evidence_play_pause")
        awaitPlayback("Pause recording")
        delay(300)
        compose.onNodeWithTag("evidence_play_pause").performClick()
        awaitPlayback("Play recording")
        compose.onNodeWithTag("evidence_play_pause").performClick()
        awaitPlayback("Pause recording")
        delay(chunks.sumOf { it.durationMs } + 1000)
        compose.mainClock.advanceTimeBy(64)
        awaitPlayback("Play recording")
        compose.onNodeWithTag("playback_error").assertDoesNotExist()
        val bookmark = dao.getBookmarksForIncident(id).first()
        liveClick("bookmark_seek_${bookmark.bookmarkId}")
        awaitPlayback("Pause recording")
        delay((chunks.sumOf { it.durationMs } - bookmark.elapsedDurationMs).coerceAtLeast(0L) + 1000)
        awaitPlayback("Play recording")
        compose.scrollLiveNode("evidence_play_pause")
        // Missing media produces an honest playback failure and failed integrity result.
        val firstFile = File(chunks.first().filePath)
        val original = firstFile.readBytes()
        try {
            firstFile.delete()
            compose.onNodeWithTag("evidence_timeline_seek").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(0f) }
            compose.onNodeWithTag("evidence_play_pause").performClick()
            compose.mainClock.advanceTimeBy(64)
            compose.waitUntil(5000) {
                compose.mainClock.advanceTimeBy(64)
                compose.onAllNodesWithTag("playback_error").fetchSemanticsNodes().isNotEmpty()
            }
            liveClick("verify_record_integrity")
            compose.mainClock.autoAdvance = true
            compose.waitUntil(10000) { compose.onAllNodesWithText("Integrity check failed:", substring = true).fetchSemanticsNodes().isNotEmpty() }
        } finally { firstFile.writeBytes(original) }
    }
}
