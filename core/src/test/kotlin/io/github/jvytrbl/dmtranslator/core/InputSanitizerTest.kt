package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import io.github.jvytrbl.dmtranslator.core.input.InputSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputSanitizerTest {
    private val sanitizer = InputSanitizer(ValidationConfig())

    @Test fun `plain Arabic sample passes through unchanged`() {
        val r = sanitizer.sanitize(Fixtures.KHAYES)!!
        assertEquals(Fixtures.KHAYES, r.text)
        assertFalse(r.truncated)
    }

    @Test fun `null, empty, whitespace-only and invisible-only input is dropped`() {
        assertNull(sanitizer.sanitize(null))
        assertNull(sanitizer.sanitize(""))
        assertNull(sanitizer.sanitize("   \n\t "))
        assertNull(sanitizer.sanitize("​⁠﻿‎"))
    }

    @Test fun `text is normalized to NFC`() {
        // "e" + combining acute -> precomposed é
        assertEquals("café", sanitizer.sanitize("café")!!.text)
    }

    @Test fun `zero-width, bidi and control characters are removed`() {
        val dirty = "‮خايس​ هنا\u0007⁦"
        assertEquals("خايس هنا", sanitizer.sanitize(dirty)!!.text)
    }

    @Test fun `newlines and tabs become single spaces and whitespace is trimmed`() {
        assertEquals("خايس هنا", sanitizer.sanitize("  خايس\n\n\tهنا ")!!.text)
    }

    @Test fun `emoji ZWJ sequences, skin tones and variation selectors survive`() {
        val family = "👨‍👩‍👧" // 👨‍👩‍👧
        val heart = "❤️" // ❤️
        val thumb = "👍🏽" // 👍🏽
        val input = "هلا $family $heart $thumb"
        assertEquals(input, sanitizer.sanitize(input)!!.text)
    }

    @Test fun `ZWJ between non-emoji characters is removed`() {
        assertEquals("خايس", sanitizer.sanitize("خا‍يس")!!.text)
    }

    @Test fun `Arabic tatweel used for emphasis is kept`() {
        assertEquals("هلااا ـــ", sanitizer.sanitize("هلااا ـــ")!!.text)
    }

    @Test fun `invisible tag characters used for prompt smuggling are removed`() {
        val smuggled = "هلا" + String(Character.toChars(0xE0069)) + String(Character.toChars(0xE0067))
        assertEquals("هلا", sanitizer.sanitize(smuggled)!!.text)
    }

    @Test fun `unpaired surrogates are removed`() {
        assertEquals("هلا", sanitizer.sanitize("هلا\uD83D")!!.text)
    }

    @Test fun `message at exactly the limit is not truncated`() {
        val text = "ع".repeat(1000)
        val r = sanitizer.sanitize(text)!!
        assertEquals(1000, r.text.codePointCount(0, r.text.length))
        assertFalse(r.truncated)
    }

    @Test fun `message one over the limit is truncated and marked`() {
        val r = sanitizer.sanitize("ع".repeat(1001))!!
        assertEquals(1000, r.text.codePointCount(0, r.text.length))
        assertTrue(r.truncated)
    }

    @Test fun `truncation counts code points and never splits an emoji surrogate pair`() {
        val r = sanitizer.sanitize("😂".repeat(1001))!!
        assertEquals(1000, r.text.codePointCount(0, r.text.length))
        assertEquals(2000, r.text.length)
        assertTrue(r.truncated)
    }

    @Test fun `custom limit is honoured`() {
        val r = sanitizer.sanitize("abcdef", maxCodePoints = 3)!!
        assertEquals("abc", r.text)
        assertTrue(r.truncated)
    }
}
