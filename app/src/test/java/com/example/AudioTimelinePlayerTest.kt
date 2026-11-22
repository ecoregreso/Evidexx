package com.example

import com.example.data.model.EvidenceChunk
import com.example.ui.vault.AudioTimelinePlayer
import com.example.ui.vault.TimelineAudioBackend
import org.junit.Test
import org.junit.Assert.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class AudioTimelinePlayerTest {
    @get:Rule val files = TemporaryFolder()
    private class Audio : TimelineAudioBackend {
        override var positionMs = 0
        var started = false
        var released = false
        lateinit var finish: () -> Unit
        lateinit var ready: () -> Unit
        override fun prepare(path: String, ready: () -> Unit, completed: () -> Unit, failed: () -> Unit) {
            this.ready = ready; finish = completed; ready()
        }
        override fun start() { started = true }
        override fun pause() { started = false }
        override fun seek(positionMs: Int) { this.positionMs = positionMs }
        override fun release() { released = true }
    }
    private fun chunks(): List<EvidenceChunk> = listOf(5000L, 5000L, 1200L).mapIndexed { i, duration ->
        EvidenceChunk("$i", "record", i, files.newFile("$i.wav").path, 100, duration, 0, "", "", "", 0.0, 0.0, 0f, 0f)
    }
    @Test fun completionAdvancesThroughAllChunksIncludingFinalPartial() {
        val outputs = mutableListOf<Audio>()
        val player = AudioTimelinePlayer(chunks()) { Audio().also(outputs::add) }
        player.toggle()
        assertTrue(player.state.value.playing)
        outputs[0].finish(); assertTrue(outputs[0].released)
        assertEquals(5000L, player.state.value.positionMs)
        outputs[1].finish(); assertEquals(10000L, player.state.value.positionMs)
        outputs[2].finish(); assertEquals(11200L, player.state.value.positionMs)
        assertFalse(player.state.value.playing)
        assertEquals(3, outputs.size)
        player.close()
    }
    @Test fun seekUsesCorrectChunkAndOffsetAndPreservesPause() {
        val outputs = mutableListOf<Audio>()
        val player = AudioTimelinePlayer(chunks()) { Audio().also(outputs::add) }
        player.seek(7500L)
        assertEquals(2500, outputs.last().positionMs)
        assertFalse(player.state.value.playing)
        player.toggle(); assertTrue(outputs.last().started)
        player.seek(10500L, true); assertEquals(500, outputs.last().positionMs)
        outputs.last().positionMs = 700; player.updatePosition()
        assertEquals(10700L, player.state.value.positionMs)
        player.toggle(); assertFalse(player.state.value.playing)
        player.close()
    }
    @Test fun missingFileIsAnErrorAndNeverClaimsPlayback() {
        val media = chunks(); java.io.File(media.first().filePath).delete()
        val player = AudioTimelinePlayer(media) { error("Missing file must not reach backend") }
        player.toggle()
        assertFalse(player.state.value.playing)
        assertNotNull(player.state.value.error)
    }
    @Test fun releasedBackendCannotAdvanceNewTimeline() {
        val outputs = mutableListOf<Audio>()
        val player = AudioTimelinePlayer(chunks()) { Audio().also(outputs::add) }
        player.toggle(); player.seek(10200L, true)
        outputs.first().finish()
        assertEquals(10200L, player.state.value.positionMs)
        assertEquals(2, outputs.size)
        player.close(); outputs.last().finish(); assertEquals(2, outputs.size)
    }
    @Test fun backendFailureIsVisibleAndReleasesPlayer() {
        val player = AudioTimelinePlayer(chunks()) { object : TimelineAudioBackend {
            override val positionMs = 0
            override fun prepare(path: String, ready: () -> Unit, completed: () -> Unit, failed: () -> Unit) { failed() }
            override fun start() {}
            override fun pause() {}
            override fun seek(positionMs: Int) {}
            override fun release() {}
        } }
        player.toggle(); assertFalse(player.state.value.playing); assertNotNull(player.state.value.error)
    }
}
