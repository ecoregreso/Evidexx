package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.recorder.ForensicVoiceTranscriber
import kotlinx.coroutines.*
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SpeechLanguagesTest {
    @Test fun immediateLanguageSwitchAndOverlappingHumanVoicesAreLogged() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File(context.cacheDir, "language-switch-overlap.wav")
        instrumentation.context.assets.open(file.name).use { input -> file.outputStream().use { input.copyTo(it) } }
        val transcriber = ForensicVoiceTranscriber(context)
        try {
            transcriber.startTranscribing(0); transcriber.submitSavedMedia(file)
            withTimeout(300000) { transcriber.finishTranscribing() }
            val lines = transcriber.recentTranscripts.value
            val proof = File(context.getExternalFilesDir(null), "live-verification/overlap-transcript.txt")
            proof.parentFile!!.mkdirs(); proof.writeText(lines.joinToString("\n") { "${it.relativeTime} ${it.speaker} [${it.language}]: ${it.text}" })
            assertTrue("English speech survives an immediate language change", lines.any { it.language == "en" && it.text.contains("wizard", true) })
            assertTrue("Spanish speech is transcribed in Spanish", lines.any { it.language == "es" && it.text.length > 10 })
            assertTrue("Distinct voices remain distinct within the window", lines.map { it.speaker }.filter { it.startsWith("Speaker ") && it != "Speaker unknown" }.distinct().size >= 2)
            assertTrue("Simultaneous speech must be explicitly marked", lines.any { it.speaker.startsWith("Overlapping speech:") })
        } finally { file.delete() }
    }
}
