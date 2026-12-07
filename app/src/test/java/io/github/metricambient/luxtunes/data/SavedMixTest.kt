package io.github.metricambient.luxtunes.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedMixTest {
    @Test
    fun namesLoseTheRadioEnding() {
        assertEquals("Example Trio", SavedMix.cleanName("Example Trio Radio"))
        assertEquals("Example Trio", SavedMix.cleanName("  Example   Trio radio "))
        assertEquals("Harbor Lights", SavedMix.cleanName("Harbor LightsRADIO"))
        assertEquals("Night Drive", SavedMix.cleanName("Night Drive"))
        assertEquals("", SavedMix.cleanName("Radio"))
    }

    @Test
    fun shownWithRadio() {
        assertEquals("Lantern Valley Radio", SavedMix("9F8E7D6C5B4A3921", "Lantern Valley", "album", "1A2B3C4D5E6F7081").shownName)
    }

    @Test
    fun changesFileCarriesTheMixes() {
        val entry = """{"id":"9F8E7D6C5B4A3921","action":"create","name":"Example Trio","kind":"artist","seed":"1A2B3C4D5E6F7081","discover":0}"""
        val text = ChangesJson.build(emptyList(), "ABC", emptyList(), radioMixes = listOf(entry))
        assertTrue(text.contains("\"radio_mixes\": ["))
        assertEquals(setOf("9F8E7D6C5B4A3921"), Remainder.parse(text)!!.radioMixes)
    }
}
