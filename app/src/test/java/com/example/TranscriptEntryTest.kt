package com.example

import com.example.data.model.parseTranscript
import org.junit.Assert.*
import org.junit.Test

class TranscriptEntryTest {
    @Test fun preservesBilingualWordsQuotesAndSeekTimes() {
        val script = """Video with audio stream initiated.
Machine transcript: English/Spanish, offline.
[+00:05.874–+00:10.000] Speaker 1 (estimated): "He said "hello"." [language=en; confidence=unavailable]
[+01:02.500–+01:05.000] Speaker 2 (estimated): "Declaración en español.
Segunda línea." [language=es; confidence=unavailable]"""
        val entries = parseTranscript(script)
        assertEquals(2, entries.size)
        assertEquals(5874L, entries.first().offsetMs)
        assertEquals(62500L, entries.last().offsetMs)
        assertEquals("He said \"hello\".", entries.first().text)
        assertEquals("es", entries.last().language)
        assertTrue(entries.last().text.contains("Segunda línea."))
    }
    @Test fun headersAndMalformedTimesDoNotInventSpeechEntries() {
        assertTrue(parseTranscript("Audio stream initiated.\nMachine transcript: English/Spanish, offline.").isEmpty())
        assertTrue(parseTranscript("[+00:NaN] Speaker 1: \"hello\" [language=en; confidence=unavailable]").isEmpty())
        assertTrue(parseTranscript("[+00:99] Speaker 1: \"hello\" [language=en; confidence=unavailable]").isEmpty())
    }
}
