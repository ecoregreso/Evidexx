package com.example

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.core.content.FileProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ui.components.TranscriptScriptCard
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class TranscriptExportTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun completeReadableScriptIsSelectableAndExportsAsUtf8() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val text = (1..12).joinToString("\n") { "[+00:$it] Speaker ${it % 2 + 1}: English statement / Declaración en español número $it." }
        val file = File(File(context.cacheDir,"evidence_exports").apply { mkdirs() }, "script-export-verification.txt").apply { writeText("old bytes".repeat(500)) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_CREATE_DOCUMENT) return null
                assertEquals("text/plain", intent.type)
                assertEquals("test-script.txt", intent.getStringExtra(Intent.EXTRA_TITLE))
                // The system picker is outside our app; supply its normal result URI.
                return Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri))
            }
        }
        instrumentation.addMonitor(monitor)
        prepareTestVault(context)
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            instrumentation.runOnMainSync { activity.setContent { TranscriptScriptCard(text, "test-script.txt", "Saved evidence transcript") } }
            compose.waitForIdle()
            compose.onNodeWithTag("transcript_script").assertTextEquals(text)
            compose.onNodeWithTag("save_transcript_script").performClick()
            withTimeout(10000) { while (file.readText() != text) delay(100) }
            compose.waitForIdle()
            compose.onNodeWithTag("save_transcript_script").assertIsEnabled()
            assertArrayEquals(text.toByteArray(Charsets.UTF_8), file.readBytes())
        } finally { instrumentation.removeMonitor(monitor); instrumentation.runOnMainSync { activity.finish() }; file.delete() }
    }
}
