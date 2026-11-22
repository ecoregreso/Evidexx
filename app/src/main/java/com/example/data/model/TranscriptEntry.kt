package com.example.data.model

data class TranscriptEntry(val time: String, val offsetMs: Long, val speaker: String, val language: String, val text: String)

/** Read-only presentation of the sealed script; never changes the original transcript. */
fun parseTranscript(script: String): List<TranscriptEntry> {
    val pattern = Regex("""^\[([^\]\n]+)] ([^\n]+?): "(.*?)" \[language=([^;\n]+); confidence=[^\]\n]+]$""",
        setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))
    return pattern.findAll(script).mapNotNull { match ->
        val (time, speaker, text, language) = match.destructured
        val start = time.substringBefore('–').removePrefix("+").split(':')
        val minutes = start.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
        val seconds = start.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null
        if (start.size != 2 || minutes < 0 || !seconds.isFinite() || seconds < 0 || seconds >= 60) return@mapNotNull null
        TranscriptEntry(time, minutes * 60000 + (seconds * 1000).toLong(), speaker, language, text)
    }.toList()
}

fun speechLanguageName(code: String): String = when (code) { "en" -> "English"; "es" -> "Spanish"; "unknown" -> "Language uncertain"; else -> "Language: $code" }
fun evidenceDuration(ms: Long): String = "%02d:%02d".format(java.util.Locale.US, ms / 60000, ms / 1000 % 60)
fun evidenceSize(bytes: Long): String = if (bytes < 1024 * 1024) "%.1f KB".format(java.util.Locale.US, bytes / 1024.0) else "%.1f MB".format(java.util.Locale.US, bytes / (1024.0 * 1024))
