package com.example.emergency

import java.text.Normalizer
import java.util.Locale
import kotlin.math.ceil

internal enum class EmergencyGesture(val label: String) {
    OFF("Card only"),
    VOLUME_DOWN("Press Volume Down three times"),
    VOLUME_UP("Press Volume Up three times"),
    QUICK_SETTINGS("Quick Settings tile")
}

internal class VolumeGesture {
    private var firstPress = 0L
    private var presses = 0

    fun reset() { presses = 0 }

    fun press(at: Long): Boolean {
        if (presses == 0 || at - firstPress !in 0..900L) {
            firstPress = at
            presses = 0
        }
        presses++
        if (presses < 3) return false
        reset()
        return true
    }
}

internal data class EmergencyProfile(val callerName: String = "", val phrase: String = "", val messageTemplate: String = "")
internal const val DEFAULT_DISPATCHER_MESSAGE = "I need police. I’m in danger and I can’t speak safely."
internal const val MAX_DISPATCHER_MESSAGE_LENGTH = 600
private val dispatcherField = Regex("\\{(name|location)\\}")

private val word = Regex("[\\p{L}\\p{M}\\p{N}]+")
internal fun emergencyWords(text: String): List<String> = word.findAll(
    Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
).map { it.value }.toList()

/** Match finalized speech from this capture. Short adjacent lines can split one spoken phrase. */
internal class EmergencyPhraseMatcher(phrase: String) {
    private val pattern = emergencyWords(phrase)
    private var tail = emptyList<String>()
    private var speaker = ""
    private var time = 0L
    private var matched = false

    fun accept(text: String, speaker: String, at: Long): Boolean {
        if (matched || pattern.isEmpty()) return false
        val adjacent = this.speaker == speaker && at - time in 0..2_500L
        val words = (if (adjacent) tail else emptyList()) + emergencyWords(text)
        tail = words.takeLast(pattern.size - 1)
        this.speaker = speaker
        time = at
        matched = (0..words.size - pattern.size).any { words.subList(it, it + pattern.size) == pattern }
        return matched
    }
}

internal data class EmergencyLocation(val latitude: Double, val longitude: Double, val accuracyMeters: Float)

internal fun emergencyLocation(
    now: Long, fixAt: Long, latitude: Double, longitude: Double, accuracyMeters: Float, mock: Boolean
): EmergencyLocation? = if (!mock && fixAt > 0 && now - fixAt in 0..30_000L &&
    latitude in -90.0..90.0 && longitude in -180.0..180.0 && accuracyMeters.isFinite() && accuracyMeters > 0f
) EmergencyLocation(latitude, longitude, accuracyMeters) else null

internal fun dispatchMessage(name: String, location: EmergencyLocation?, template: String = ""): String {
    val caller = name.trim()
    val coordinates = location?.let {
        String.format(Locale.US, "latitude %.6f, longitude %.6f, within %.0f meters",
            it.latitude, it.longitude, ceil(it.accuracyMeters.toDouble()))
    }
    val wording = template.trim().take(MAX_DISPATCHER_MESSAGE_LENGTH).ifBlank { DEFAULT_DISPATCHER_MESSAGE }
    val identity = if (caller.isNotEmpty() && "{name}" !in wording) "My name is $caller. " else ""
    val position = when {
        "{location}" in wording -> ""
        coordinates != null -> " My phone estimates my location at $coordinates."
        else -> " My current location is unavailable."
    }
    val message = dispatcherField.replace(wording) { field ->
        if (field.groupValues[1] == "name") caller.ifBlank { "caller name unavailable" }
        else coordinates ?: "current location unavailable"
    }
    return "$identity$message$position"
}
