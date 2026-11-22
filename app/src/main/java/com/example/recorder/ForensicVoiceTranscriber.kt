package com.example.recorder

import android.content.Context
import com.example.crypto.Sha256Util
import com.k2fsa.sherpa.onnx.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.*

data class LiveTranscriptLine(
    val timestampMs: Long,
    val relativeTime: String,
    val text: String,
    val speaker: String = "Speaker unknown",
    val hash: String = "",
    val language: String = "unknown",
    val confidence: Double = Double.NaN
)

/** Multilingual transcription and learned speaker-turn segmentation over the saved evidence audio. */
class ForensicVoiceTranscriber(
    private val context: Context,
    private val onTranscriptFinalized: (LiveTranscriptLine) -> Unit = {}
) : VoiceTranscriber {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val active = MutableStateFlow(false)
    override val isTranscribing = active.asStateFlow()
    private val interim = MutableStateFlow("")
    override val interimCaption = interim.asStateFlow()
    private val recent = MutableStateFlow<List<LiveTranscriptLine>>(emptyList())
    override val recentTranscripts: StateFlow<List<LiveTranscriptLine>> = recent.asStateFlow()
    private data class Work(val file: File, val done: CompletableDeferred<Unit> = CompletableDeferred())
    private var queue: Channel<Work>? = null
    companion object { private val modelLease = Mutex() }
    private var worker: Deferred<Unit>? = null
    override fun clearTranscripts() { recent.value = emptyList(); interim.value = "" }
    override fun startTranscribing(startTimeMs: Long) {
        check(worker == null || worker!!.isCompleted) { "Previous transcript is unfinished." }
        active.value = true
        interim.value = "Loading English / Spanish speech recognition…"
        val files = Channel<Work>(Channel.RENDEZVOUS).also { queue = it }
        worker = scope.async {
            val workerContext = currentCoroutineContext()
            var leaseHeld = false
            // Short boundary fragments are too weak to establish a new voice identity.
            // Keep them unknown until the rolling context supplies at least 1.5 seconds.
            val speakers = SpeakerClusterer(maximumDistance = .30, minimumFrames = 150)
            var sourceRate = 0
            var offset = 0.0
            var speakerHistory = FloatArray(0)
            val pending = ByteArrayOutputStream()
            try {
                // A cancelled native inference may still be returning. Wait for its sole lease
                // instead of rejecting an immediate retry or allocating another model instance.
                interim.value = "Waiting for previous speech processing to finish cleanup…"
                modelLease.lock()
                leaseHeld = true
                workerContext.ensureActive()
                val models = SpeechModels.get(context)
                workerContext.ensureActive()
                interim.value = "Listening — text appears as each short audio segment is processed."
                fun transcribe(raw: ByteArray, final: Boolean) {
                    workerContext.ensureActive()
                    if (raw.isEmpty()) return
                    val duration = raw.size.toDouble() / (sourceRate * 2)
                    interim.value = "Processing saved speech at +${offset.toInt()}s…"
                    val historySeconds = speakerHistory.size / 16000.0
                    val samples = speakerHistory + resampleSpeech(raw, sourceRate)
                    val contextDuration = samples.size / 16000.0
                    val contextOffset = offset - historySeconds
                    // Speakers need conversational context even though captions must not
                    // wait for it. Analyze up to 20 seconds, but emit only the new five.
                    val segments = synchronized(models) { models.diarizer.process(samples).sortedBy { it.start } }
                    // Local diarization cluster numbers are mapped back to session-wide acoustic identities.
                    val identities = mutableMapOf<Int, String>()
                    for ((speaker, turns) in segments.groupBy { it.speaker }) {
                        val clean = turns.filter { turn -> segments.none { it.speaker != speaker && it.start < turn.end && it.end > turn.start } }
                        val chosen = (clean.ifEmpty { turns }).maxByOrNull { it.end - it.start } ?: continue
                        val audio = samples.copyOfRange((chosen.start * 16000).toInt().coerceIn(0, samples.size), (chosen.end * 16000).toInt().coerceIn(0, samples.size))
                        val stream = models.embedding.createStream()
                        try {
                            stream.acceptWaveform(audio, 16000); stream.inputFinished()
                            val vector = if (models.embedding.isReady(stream)) models.embedding.compute(stream).map { it.toDouble() }.toDoubleArray() else null
                            identities[speaker] = speakers.identify(vector, audio.size / 160, identities.values.toSet())
                        } finally { stream.release() }
                    }
                    // Split at every detected turn/overlap boundary; simultaneous voices are explicitly logged.
                    val boundaries = (segments.flatMap { listOf(it.start.toDouble(), it.end.toDouble()) } + historySeconds + contextDuration).distinct().sorted()
                    for (i in 0 until boundaries.size - 1) {
                        val start = boundaries[i].coerceIn(historySeconds, contextDuration); val end = boundaries[i + 1].coerceIn(start, contextDuration)
                        if (end - start < .15) continue
                        val midpoint = (start + end) / 2
                        val speaking = segments.filter { it.start <= midpoint && it.end > midpoint }.map { it.speaker }.distinct()
                        if (speaking.isEmpty()) continue
                        val labels = speaking.map { identities[it] ?: "Speaker unknown" }.distinct()
                        val label = if (speaking.size > 1) "Overlapping speech: ${labels.joinToString(" + ")}" else labels.single()
                        val begin = ((start - .1).coerceAtLeast(0.0) * 16000).toInt()
                        val stop = ((end + .1).coerceAtMost(contextDuration) * 16000).toInt().coerceAtMost(samples.size)
                        val stream = models.recognizer.createStream()
                        val result = try {
                            stream.acceptWaveform(samples.copyOfRange(begin, stop), 16000)
                            synchronized(models) { models.recognizer.decode(stream); models.recognizer.getResult(stream) }
                        } finally { stream.release() }
                        val text = result.text.trim()
                        if (text.isBlank()) continue
                        val language = result.lang.removePrefix("<|").removeSuffix("|>").ifBlank { "unknown" }
                        fun time(seconds: Double): String { val ms = (seconds * 1000).toLong(); return "+%02d:%02d.%03d".format(ms / 60000, ms / 1000 % 60, ms % 1000) }
                        val range = "${time(contextOffset + start)}–${time(contextOffset + end)}"
                        val line = LiveTranscriptLine(startTimeMs + ((contextOffset + start) * 1000).toLong(), range, text, label,
                            Sha256Util.hashString("$range:$label:$language:$text"), language)
                        recent.value = (recent.value + line).takeLast(100)
                        workerContext.ensureActive()
                        if (!active.value) throw CancellationException("Transcript processing interrupted")
                        onTranscriptFinalized(line)
                    }
                    speakerHistory = samples.copyOfRange((samples.size - 15 * 16000).coerceAtLeast(0), samples.size)
                    offset += duration
                    interim.value = if (final) "" else "Listening for the next completed speech segment…"
                }
                for (work in files) {
                workerContext.ensureActive()
                RecordedAudioDecoder().decode(work.file, { rate ->
                    if (sourceRate == 0) sourceRate = rate else check(sourceRate == rate) { "Recorded sample rate changed." }
                }, { bytes, count ->
                    pending.write(bytes, 0, count)
                    // Match capture's five-second cadence; a 20-second buffer made short
                    // recordings appear to have no live transcription at all.
                    val windowBytes = sourceRate * 2 * 5
                    while (pending.size() >= windowBytes) {
                        val all = pending.toByteArray()
                        transcribe(all.copyOfRange(0, windowBytes), false)
                        pending.reset(); pending.write(all, windowBytes, all.size - windowBytes)
                    }
                })
                workerContext.ensureActive()
                work.done.complete(Unit)
                }
                transcribe(pending.toByteArray(), true)
                interim.value = ""
            } catch (error: Exception) {
                interim.value = "Transcription failed: ${error.message ?: "speech recognition unavailable"}. Saved audio is retained; retry from the evidence record."
                files.close(error)
                throw error
            } finally { if (leaseHeld) modelLease.unlock(); active.value = false }
        }
    }
    override suspend fun submitSavedMedia(file: File) {
        val work = Work(file)
        checkNotNull(queue).send(work)
        select<Unit> {
            work.done.onAwait { }
            checkNotNull(worker).onAwait { check(work.done.isCompleted) { "Speech worker stopped before processing the segment." } }
        }
    }
    override fun stopTranscribing() { queue?.close() }
    override fun cancelTranscribing() { active.value = false; queue?.cancel(); worker?.cancel() }
    override suspend fun finishTranscribing() { queue?.close(); try { worker?.await() } catch (e: CancellationException) { worker?.cancel(); throw e } finally { queue = null; active.value = false } }
}

/** Windowed-sinc low-pass resampling preserves speech timing and rejects downsampling aliases. */
internal fun resampleSpeech(bytes: ByteArray, sourceRate: Int): FloatArray {
    require(sourceRate > 0 && bytes.size % 2 == 0)
    val count = bytes.size / 2
    if (count == 0) return FloatArray(0)
    val input = FloatArray(count) { i -> (((bytes[i * 2].toInt() and 255) or (bytes[i * 2 + 1].toInt() shl 8)).toShort().toFloat() / 32768f) }
    if (sourceRate == 16000) return input
    val ratio = sourceRate / 16000.0
    val cutoff = min(1.0, 1.0 / ratio) * .95
    fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
    val divisor = gcd(sourceRate, 16000)
    // Rational sample rates repeat their filter phases (160 phases at 44.1 kHz).
    // Calculate sin/cos once per phase instead of millions of times per audio chunk.
    val kernels = Array(16000 / divisor) { phase ->
        val weights = DoubleArray(33) { tapIndex ->
            val distance = phase.toDouble() / (16000 / divisor) - (tapIndex - 16)
            if (abs(distance) > 16) return@DoubleArray 0.0
            val x = PI * distance * cutoff
            val sinc = if (abs(x) < 1e-8) 1.0 else sin(x) / x
            sinc * (.5 + .5 * cos(PI * distance / 16)) * cutoff
        }
        val sum = weights.sum()
        DoubleArray(33) { weights[it] / sum }
    }
    return FloatArray((count / ratio).roundToInt()) { index ->
        val position = index.toLong() * sourceRate
        val center = (position / 16000).toInt()
        val kernel = kernels[((position % 16000) / divisor).toInt()]
        var value = 0.0
        for (tap in kernel.indices) value += input[(center + tap - 16).coerceIn(0, count - 1)] * kernel[tap]
        value.toFloat()
    }
}

private object SpeechModels {
    data class Models(val recognizer: OfflineRecognizer, val diarizer: OfflineSpeakerDiarization, val embedding: SpeakerEmbeddingExtractor)
    private data class Asset(val bytes: Long, val sha256: String)
    private val assets = mapOf(
        "base-decoder.int8.onnx" to Asset(130672026, "9759d217388a01b3a4c7c15533201067b48ae819c4daafc8624e64b9409dc02d"),
        "base-encoder.int8.onnx" to Asset(29120534, "0b8fb1304b6109976038efff5ace81720e00386f3ff6b54ee8c75291ca0a1e11"),
        "base-tokens.txt" to Asset(816730, "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126"),
        "embedding.onnx" to Asset(26534365, "5ef208a9da1453335308a6b6f4e6dfbd7e183a38b604de0a57664f45d257fe94"),
        "model.int8.onnx" to Asset(1540506, "d582f4b4c6b48205de7e0643c57df0df5615a3c176189be3fc461e9d18827b5d")
    )
    private var loaded: Models? = null
    @Synchronized fun get(context: Context): Models {
        loaded?.let { return it }
        fun model(name: String): String {
            val expected = checkNotNull(assets[name]) { "Unknown speech model: $name" }
            val root = File(context.noBackupFilesDir, "speech2").apply { mkdirs() }
            val file = File(root, name)
            SpeechModelCache.install(file, expected.bytes, expected.sha256) {
                context.assets.open("speech2/$name")
            }
            return file.absolutePath
        }
        val embeddingConfig = SpeakerEmbeddingExtractorConfig(model("embedding.onnx"), numThreads = 2)
        var recognizer: OfflineRecognizer? = null; var diarizer: OfflineSpeakerDiarization? = null
        try {
            recognizer = OfflineRecognizer(config = OfflineRecognizerConfig(modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(encoder = model("base-encoder.int8.onnx"), decoder = model("base-decoder.int8.onnx"), language = "", task = "transcribe"),
                tokens = model("base-tokens.txt"), numThreads = 2)))
            diarizer = OfflineSpeakerDiarization(config = OfflineSpeakerDiarizationConfig(
                segmentation = OfflineSpeakerSegmentationModelConfig(pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(model("model.int8.onnx")), numThreads = 2),
                embedding = embeddingConfig, clustering = FastClusteringConfig(numClusters = -1, threshold = .25f)))
            return Models(recognizer, diarizer, SpeakerEmbeddingExtractor(config = embeddingConfig)).also { loaded = it }
        } catch (e: Exception) { recognizer?.release(); diarizer?.release(); throw e }
    }
}
