package com.example.ui.vault

import android.media.MediaPlayer
import android.view.Surface
import com.example.data.model.EvidenceChunk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

internal interface TimelineAudioBackend {
    val positionMs: Int
    fun prepare(path: String, ready: () -> Unit, completed: () -> Unit, failed: () -> Unit)
    fun start()
    fun pause()
    fun seek(positionMs: Int)
    fun release()
    fun setSurface(surface: Surface?) {}
}

private class AndroidTimelineAudio : TimelineAudioBackend {
    private val player = MediaPlayer()
    private var dataSource: android.media.MediaDataSource? = null
    override val positionMs get() = player.currentPosition
    override fun prepare(path: String, ready: () -> Unit, completed: () -> Unit, failed: () -> Unit) {
        dataSource = com.example.security.EvidenceFiles.dataSource(File(path))
        player.setDataSource(dataSource!!)
        player.setOnPreparedListener { ready() }
        player.setOnCompletionListener { completed() }
        player.setOnErrorListener { _, _, _ -> failed(); true }
        player.prepareAsync()
    }
    override fun start() = player.start()
    override fun pause() = player.pause()
    override fun seek(positionMs: Int) = player.seekTo(positionMs)
    override fun release() { player.release(); dataSource?.close(); dataSource = null }
    override fun setSurface(surface: Surface?) = player.setSurface(surface)
}

data class AudioTimelineState(val playing: Boolean = false, val positionMs: Long = 0L, val error: String? = null)

/** A timeline over every progressive WAV, including the final partial file. */
class AudioTimelinePlayer internal constructor(
    private val chunks: List<EvidenceChunk>,
    private val factory: () -> TimelineAudioBackend
) {
    constructor(chunks: List<EvidenceChunk>) : this(chunks, { AndroidTimelineAudio() })
    private val mutableState = MutableStateFlow(AudioTimelineState())
    val state = mutableState.asStateFlow()
    val durationMs = chunks.sumOf { it.durationMs }
    private var backend: TimelineAudioBackend? = null
    private var surface: Surface? = null
    fun setVideoSurface(value: Surface?) { surface = value; backend?.setSurface(value) }
    private var index = 0
    private var prepared = false
    private var generation = 0
    private var disposed = false
    private fun chunkStart(i: Int) = chunks.take(i).sumOf { it.durationMs }

    fun toggle() {
        if (mutableState.value.playing) {
            updatePosition()
            if (prepared) backend?.pause()
            mutableState.value = mutableState.value.copy(playing = false)
        } else {
            val position = mutableState.value.positionMs.takeIf { it < durationMs } ?: 0L
            seek(position, true)
        }
    }

    fun seek(position: Long, play: Boolean = mutableState.value.playing) {
        if (disposed) return
        val target = position.coerceIn(0L, durationMs)
        generation++
        backend?.release(); backend = null; prepared = false
        mutableState.value = AudioTimelineState(play, target)
        if (chunks.isEmpty() || target == durationMs) {
            mutableState.value = mutableState.value.copy(playing = false)
            return
        }
        index = chunks.indices.first { target < chunkStart(it) + chunks[it].durationMs }
        val offset = (target - chunkStart(index)).toInt()
        val chunk = chunks[index]
        if (!File(chunk.filePath).isFile) { fail("Recorded media file is missing."); return }
        val token = generation
        try {
            val current = factory()
            backend = current
            current.setSurface(surface)
            current.prepare(chunk.filePath, ready = {
                if (token == generation && !disposed) {
                    try {
                        prepared = true
                        current.seek(offset)
                        if (mutableState.value.playing) current.start()
                    } catch (_: Exception) { fail("Recorded media cannot be played.") }
                }
            }, completed = {
                if (token == generation && !disposed) {
                    val next = chunkStart(index) + chunk.durationMs
                    seek(next, mutableState.value.playing)
                }
            }, failed = { if (token == generation && !disposed) fail("Recorded media cannot be played.") })
        } catch (_: Exception) { fail("Recorded media cannot be played.") }
    }

    fun updatePosition() {
        if (!prepared || !mutableState.value.playing) return
        try { mutableState.value = mutableState.value.copy(positionMs = (chunkStart(index) + (backend?.positionMs ?: 0)).coerceAtMost(durationMs)) }
        catch (_: Exception) { fail("Playback was interrupted.") }
    }
    private fun fail(message: String) {
        generation++; backend?.release(); backend = null; prepared = false
        mutableState.value = mutableState.value.copy(playing = false, error = message)
    }
    fun close() { disposed = true; generation++; backend?.release(); backend = null; prepared = false }
}
