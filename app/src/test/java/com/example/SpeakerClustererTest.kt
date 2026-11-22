package com.example

import com.example.recorder.SpeakerClusterer
import org.junit.Assert.*
import org.junit.Test

class SpeakerClustererTest {
    @Test fun distinctSimultaneousVoicesCannotCollapseIntoOneSessionLabel() {
        val cluster = SpeakerClusterer(maximumDistance = .30)
        val first = cluster.identify(doubleArrayOf(1.0, 0.0), 500)
        val second = cluster.identify(doubleArrayOf(.95, .3), 500, setOf(first))
        assertNotEquals(first, second)
        assertEquals(first, cluster.identify(doubleArrayOf(1.0, 0.0), 500))
        assertEquals(second, cluster.identify(doubleArrayOf(.95, .3), 500, setOf(first)))
    }
    @Test fun changingVoiceGetsNewLabelAndReturningVoiceKeepsOriginalLabel() {
        val cluster = SpeakerClusterer()
        assertEquals("Speaker 1 (estimated)", cluster.identify(doubleArrayOf(1.0, 0.0), 500))
        assertEquals("Speaker 2 (estimated)", cluster.identify(doubleArrayOf(0.0, 1.0), 500))
        assertEquals("Speaker 1 (estimated)", cluster.identify(doubleArrayOf(.99, .01), 500))
        assertEquals(2, cluster.speakerCount)
    }
    @Test fun insufficientSpeechAndInvalidEmbeddingsDoNotInventSpeakers() {
        val cluster = SpeakerClusterer()
        listOf(null, doubleArrayOf(), doubleArrayOf(0.0, 0.0), doubleArrayOf(Double.NaN, 1.0)).forEach {
            assertEquals("Speaker unknown", cluster.identify(it, 500))
        }
        assertEquals("Speaker unknown", cluster.identify(doubleArrayOf(1.0, 0.0), 149))
        assertEquals(0, cluster.speakerCount)
        cluster.identify(doubleArrayOf(1.0, 0.0), 500)
        assertEquals("Speaker unknown", cluster.identify(doubleArrayOf(1.0), 500))
    }
}
