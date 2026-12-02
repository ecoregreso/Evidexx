package com.example

import com.example.emergency.EmergencyPhraseMatcher
import com.example.emergency.VolumeGesture
import com.example.emergency.dispatchMessage
import com.example.emergency.emergencyLocation
import org.junit.Assert.*
import org.junit.Test

class EmergencyTriggerTest {
    @Test fun volumeRequiresThreePressesInTheSameWindow() {
        val gesture = VolumeGesture()
        assertFalse(gesture.press(0))
        assertFalse(gesture.press(700))
        assertFalse(gesture.press(901))
        assertFalse(gesture.press(1100))
        assertTrue(gesture.press(1350))
        assertFalse(gesture.press(1500))
        gesture.reset()
        assertFalse(gesture.press(1600))
    }

    @Test fun recognitionUsesWholeWordsAndDeliversOnce() {
        val matcher = EmergencyPhraseMatcher("  Jásper  ")
        assertFalse(matcher.accept("jásperwell", "Speaker 1", 20))
        assertTrue(matcher.accept("JÁSPER!", "Speaker 1", 30))
        assertFalse(matcher.accept("Jásper", "Speaker 1", 40))
        assertFalse(EmergencyPhraseMatcher("").accept("Help", "Speaker 1", 40))
    }

    @Test fun adjacentCaptionLinesCanContainOnePhrase() {
        val matcher = EmergencyPhraseMatcher("violet lantern")
        assertFalse(matcher.accept("violet", "Speaker 1", 1_000))
        assertFalse(matcher.accept("lantern", "Speaker 2", 1_500))
        assertFalse(matcher.accept("violet", "Speaker 1", 2_000))
        assertFalse(matcher.accept("lantern", "Speaker 1", 5_001))
        assertFalse(matcher.accept("violet", "Speaker 1", 5_501))
        assertTrue(matcher.accept("Lantern.", "Speaker 1", 6_001))
    }

    @Test fun dispatchMessageUsesOnlyFreshNonMockFixes() {
        val fix = emergencyLocation(12_000, 11_000, 0.0, 0.0, 17f, false)
        assertNotNull(fix)
        assertTrue(dispatchMessage("Javier Ramos", fix).contains("Javier Ramos"))
        assertTrue(dispatchMessage("Javier Ramos", fix).contains("within 17 meters"))
        assertNull(emergencyLocation(90_000, 11_000, 34.1, -118.3, 17f, false))
        assertNull(emergencyLocation(12_000, 11_000, 34.1, -118.3, 17f, true))
        assertNull(emergencyLocation(12_000, 11_000, 150.0, -118.3, 17f, false))
        assertTrue(dispatchMessage("", null).contains("location is unavailable"))
    }

    @Test fun customDispatcherMessageFillsOrAppendsCallerDetails() {
        val fix = emergencyLocation(12_000, 11_000, 34.1, -118.3, 11.6f, false)
        assertEquals("I’m Javier Ramos.\nPlease send police to latitude 34.100000, longitude -118.300000, within 12 meters.",
            dispatchMessage("Javier Ramos", fix, "I’m {name}.\nPlease send police to {location}."))
        assertEquals("My name is Javier Ramos. Please send officers. My current location is unavailable.",
            dispatchMessage("Javier Ramos", null, "Please send officers."))
        assertTrue(dispatchMessage("", null, "   ").contains("I need police."))
    }
}
