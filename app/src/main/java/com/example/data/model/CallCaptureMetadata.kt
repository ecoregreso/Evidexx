package com.example.data.model

import org.json.JSONObject
import org.json.JSONTokener

enum class CallDirection { INCOMING, OUTGOING, UNKNOWN }

/**
 * User-provided context for a manual microphone recording of a speakerphone call.
 * This describes the user's affirmation; it does not verify the parties or their consent.
 * The encoded value uses an existing sealed metadata field, keeping old evidence unchanged.
 */
data class CallCaptureMetadata(
    val callerName: String = "",
    val callerNumber: String = "",
    val direction: CallDirection = CallDirection.UNKNOWN,
    val consentAffirmed: Boolean = false,
    val noticeRequested: Boolean = false,
    val consentAffirmedAtMs: Long = 0
) {
    init {
        require(callerName.length <= MAX_NAME_LENGTH) { "Caller name must be at most $MAX_NAME_LENGTH characters." }
        require(callerNumber.length <= MAX_NUMBER_LENGTH) { "Caller number must be at most $MAX_NUMBER_LENGTH characters." }
        require(callerName.none(::unsupportedCharacter) && callerNumber.none(::unsupportedCharacter)) {
            "Caller details cannot contain control characters or line breaks."
        }
        require(consentAffirmedAtMs >= 0) { "Consent affirmation time is invalid." }
    }

    fun validate() {
        require(consentAffirmed) { "Affirm consent from everyone being recorded before starting call capture." }
    }

    /** A UI draft uses zero; admission stamps it with the recorder's actual start time. */
    fun atCaptureTime(now: Long): CallCaptureMetadata {
        validate()
        require(now > 0 && consentAffirmedAtMs <= now) { "Consent affirmation time cannot be in the future." }
        return if (consentAffirmedAtMs == 0L) copy(consentAffirmedAtMs = now) else this
    }

    fun encode(): String {
        validate()
        return PREFIX + JSONObject()
            .put("callerName", callerName)
            .put("callerNumber", callerNumber)
            .put("direction", direction.name)
            .put("consentAffirmed", consentAffirmed)
            .put("noticeRequested", noticeRequested)
            .put("consentAffirmedAtMs", consentAffirmedAtMs)
            .put("captureMode", CAPTURE_MODE)
            .toString()
    }

    fun humanReadable(): String = buildString {
        append("CALL CONTEXT: Manual microphone / speakerphone capture; both-party audio capture is unverified.\n")
        append("Caller name provided by user: ${callerName.ifBlank { "not provided" }}.\n")
        append("Caller number provided by user: ${callerNumber.ifBlank { "not provided" }}.\n")
        append("Call direction provided by user: ${direction.name.lowercase()}.\n")
        append("Consent: ${if (consentAffirmed) "user-affirmed" else "not affirmed"}; consent and participant identity are unverified. Affirmation time (Unix ms): $consentAffirmedAtMs.\n")
        append("Audible recording notice requested: $noticeRequested. A request does not verify that another party heard a notice.\n")
    }

    companion object {
        const val PREFIX = "EVIDDEX_CALL_V1\n"
        const val CAPTURE_MODE = "MICROPHONE_SPEAKERPHONE"
        const val MAX_NAME_LENGTH = 200
        const val MAX_NUMBER_LENGTH = 64
        private const val MAX_ENCODED_LENGTH = 4096
        private val FIELDS = setOf("callerName", "callerNumber", "direction", "consentAffirmed", "noticeRequested", "consentAffirmedAtMs", "captureMode")

        private fun unsupportedCharacter(char: Char): Boolean = char.isISOControl() ||
            char in '\u2028'..'\u202e' || char in '\u2066'..'\u2069'

        /** Legacy free text and unsupported or malformed call metadata remain uninterpreted. */
        fun decode(raw: String): CallCaptureMetadata? {
            if (!raw.startsWith(PREFIX) || raw.length > MAX_ENCODED_LENGTH) return null
            return try {
                val tokenizer = JSONTokener(raw.removePrefix(PREFIX))
                val value = tokenizer.nextValue() as? JSONObject ?: return null
                require(tokenizer.nextClean() == '\u0000')
                require(value.keys().asSequence().toSet() == FIELDS)
                fun string(key: String) = (value.get(key) as? String) ?: error("Invalid $key")
                fun boolean(key: String) = (value.get(key) as? Boolean) ?: error("Invalid $key")
                require(string("captureMode") == CAPTURE_MODE)
                val time = value.get("consentAffirmedAtMs")
                require(time is Long || time is Int)
                CallCaptureMetadata(string("callerName"), string("callerNumber"),
                    CallDirection.valueOf(string("direction")), boolean("consentAffirmed"),
                    boolean("noticeRequested"), (time as Number).toLong()).also { it.validate() }
            } catch (_: Exception) { null }
        }
    }
}
