package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import io.github.jvytrbl.dmtranslator.core.detect.SourceLang
import io.github.jvytrbl.dmtranslator.core.input.InputPipeline
import io.github.jvytrbl.dmtranslator.core.input.OutgoingInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputPipelineTest {
    private val pipeline = InputPipeline(ValidationConfig())

    @Test fun `samples pass the gate after sanitizing`() {
        val out = pipeline.prepareIncoming(Fixtures.SAMPLES, arabiziEnabled = false)
        assertEquals(Fixtures.SAMPLES, out.map { it.text })
        assertTrue(out.all { it.source == SourceLang.AR })
    }

    @Test fun `gate is re-checked after sanitizing so invisible-only Arabic is never sent`() {
        // U+061C ARABIC LETTER MARK is in the Arabic block but is a format control, removed by the sanitizer.
        val out = pipeline.prepareIncoming(listOf("hello؜ there"), arabiziEnabled = false)
        assertTrue(out.isEmpty())
    }

    @Test fun `English and empty strings are filtered out`() {
        val out = pipeline.prepareIncoming(listOf("hi", "", "  ", Fixtures.KHAYES), arabiziEnabled = false)
        assertEquals(listOf(Fixtures.KHAYES), out.map { it.text })
    }

    @Test fun `duplicates that differ only by invisible characters collapse to one`() {
        val out = pipeline.prepareIncoming(listOf(Fixtures.KHAYES, "​" + Fixtures.KHAYES + " "), arabiziEnabled = false)
        assertEquals(1, out.size)
    }

    @Test fun `mixed Arabic-English message keeps its English part`() {
        val out = pipeline.prepareIncoming(listOf(Fixtures.MIXED_AR_EN), arabiziEnabled = false)
        assertEquals(Fixtures.MIXED_AR_EN, out.single().text)
    }

    @Test fun `overlong message is truncated and flagged`() {
        val c = pipeline.prepareIncoming(listOf("ع".repeat(1500)), arabiziEnabled = false).single()
        assertTrue(c.truncated)
        assertEquals(1000, c.text.length)
    }

    @Test fun `candidate toString never contains the message text`() {
        val c = pipeline.prepareIncoming(listOf(Fixtures.KHAYES), arabiziEnabled = false).single()
        assertFalse(c.toString().contains("خايس"))
    }

    @Test fun `outgoing text is sanitized`() {
        val r = pipeline.prepareOutgoing("  see you​ tomorrow \n") as OutgoingInput.Ok
        assertEquals("see you tomorrow", r.text)
    }

    @Test fun `outgoing empty text is rejected`() {
        assertEquals(OutgoingInput.Empty, pipeline.prepareOutgoing("​  "))
        assertEquals(OutgoingInput.Empty, pipeline.prepareOutgoing(null))
    }

    @Test fun `outgoing text at the limit passes and one over is rejected, never silently cut`() {
        assertTrue(pipeline.prepareOutgoing("a".repeat(1000)) is OutgoingInput.Ok)
        assertEquals(OutgoingInput.TooLong(1000), pipeline.prepareOutgoing("a".repeat(1001)))
    }

    @Test fun `context keeps readable lines in order in any language and drops empty or symbol-only ones`() {
        val p = InputPipeline(ValidationConfig())
        assertEquals(listOf("I see", Fixtures.KHAYES, "Ahaaa"), p.prepareContext(listOf("I see", "", null, "9:46", Fixtures.KHAYES, "🙂", "Ahaaa")))
    }
}
