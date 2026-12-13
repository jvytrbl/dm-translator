package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import io.github.jvytrbl.dmtranslator.core.detect.LanguageDetector
import io.github.jvytrbl.dmtranslator.core.detect.SourceLang
import io.github.jvytrbl.dmtranslator.core.translate.Prompts
import io.github.jvytrbl.dmtranslator.core.translate.TargetLang
import io.github.jvytrbl.dmtranslator.core.validate.IncomingValidation
import io.github.jvytrbl.dmtranslator.core.validate.OutgoingValidation
import io.github.jvytrbl.dmtranslator.core.validate.OutputValidator
import io.github.jvytrbl.dmtranslator.core.validate.SentMessage
import io.github.jvytrbl.dmtranslator.core.validate.ValidationFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cantonese, Korean and Japanese detection and validation, plus the optional pronunciation field. */
class MultilingualTest {
    private val config = ValidationConfig()
    private val detector = LanguageDetector(config)
    private val validator = OutputValidator(config)

    // --- detection ---

    @Test fun `Korean Hangul is detected as Korean`() {
        assertEquals(SourceLang.KO, detector.detect("진짜 대박 ㅋㅋㅋ", arabiziEnabled = false))
        assertEquals(SourceLang.KO, detector.detect("omg 헐 really", arabiziEnabled = false))
    }

    @Test fun `any kana makes Han text Japanese`() {
        assertEquals(SourceLang.JA, detector.detect("今日は疲れたー", arabiziEnabled = false))
        assertEquals(SourceLang.JA, detector.detect("マジで草", arabiziEnabled = false))
    }

    @Test fun `Cantonese words make Han text Cantonese`() {
        assertEquals(SourceLang.YUE, detector.detect("我哋喺邊度食飯", arabiziEnabled = false))
        assertEquals(SourceLang.YUE, detector.detect("佢唔係咁講嘅", arabiziEnabled = false))
    }

    @Test fun `Han text without Cantonese words or kana stays Mandarin`() {
        assertEquals(SourceLang.ZH, detector.detect(Fixtures.CHINESE, arabiziEnabled = false))
        assertEquals(SourceLang.ZH, detector.detect("我刚刚吃完饭", arabiziEnabled = false))
    }

    @Test fun `Arabic still wins when it is the main script`() {
        assertEquals(SourceLang.AR, detector.detect(Fixtures.KHAYES, arabiziEnabled = false))
    }

    // --- outgoing script checks ---

    private fun outgoing(text: String, target: TargetLang) =
        validator.validateOutgoing("""{"text":"$text"}""", "see you tomorrow", target)

    @Test fun `Korean replies must be Hangul`() {
        assertTrue(outgoing("내일 봐", TargetLang.KOREAN) is OutgoingValidation.Valid)
        assertEquals(OutgoingValidation.Rejected(ValidationFailure.WRONG_SCRIPT), outgoing("明天见", TargetLang.KOREAN))
    }

    @Test fun `Japanese replies accept kana with kanji`() {
        assertTrue(outgoing("また明日ね", TargetLang.JAPANESE) is OutgoingValidation.Valid)
        assertEquals(OutgoingValidation.Rejected(ValidationFailure.WRONG_SCRIPT), outgoing("내일 봐", TargetLang.JAPANESE))
    }

    @Test fun `Cantonese replies must be Chinese characters`() {
        assertTrue(outgoing("聽日見啦", TargetLang.CANTONESE) is OutgoingValidation.Valid)
        assertEquals(OutgoingValidation.Rejected(ValidationFailure.WRONG_SCRIPT), outgoing("see you", TargetLang.CANTONESE))
    }

    @Test fun `every target has its own outgoing prompt`() {
        val prompts = TargetLang.entries.map { Prompts.outgoingSystem(it) }
        assertEquals(prompts.size, prompts.toSet().size)
    }

    // --- incoming for the new languages, and pronunciation ---

    private fun item(romanization: String?, lang: String = "ko", omit: Boolean = false): String {
        val rom = if (omit) "" else ",\"romanization\":" + (romanization?.let { "\"$it\"" } ?: "null")
        return """{"items":[{"id":"m1","source_lang":"$lang","translation":"Wow, really","slang_notes":[],"tone":"excited","ambiguous":false,"alternative":null$rom}]}"""
    }

    private val korean = SentMessage("m1", "진짜 대박", SourceLang.KO)

    private fun valid(raw: String) = (validator.validateIncoming(raw, listOf(korean)) as IncomingValidation.Checked).valid.getValue("m1")

    @Test fun `new source languages are accepted`() {
        assertEquals("Wow, really", valid(item("jinjja daebak")).translation)
        assertEquals("Wow, really", valid(item(null, lang = "yue")).translation)
        assertEquals("Wow, really", valid(item(null, lang = "ja")).translation)
    }

    @Test fun `pronunciation in Latin letters is kept`() {
        assertEquals("jinjja daebak", valid(item("jinjja daebak")).romanization)
        assertEquals("wǒ gānggāng chī wán fàn", valid(item("wǒ gānggāng chī wán fàn")).romanization)
    }

    @Test fun `pronunciation that is not in Latin letters is dropped, translation still shown`() {
        val v = valid(item("진짜 대박"))
        assertNull(v.romanization)
        assertEquals("Wow, really", v.translation)
    }

    @Test fun `missing or null pronunciation is fine`() {
        assertNull(valid(item(null, omit = true)).romanization)
        assertNull(valid(item(null)).romanization)
    }

    @Test fun `overlong pronunciation is dropped`() {
        assertNull(valid(item("a".repeat(config.maxRomanizationChars + 1))).romanization)
    }

    @Test fun `pronunciation is only requested when enabled`() {
        assertTrue(Prompts.incomingSystem(quick = true, romanize = false).contains("NO PRONUNCIATION"))
        assertFalse(Prompts.incomingSystem(quick = true, romanize = true).contains("NO PRONUNCIATION"))
        assertTrue(Prompts.incomingSystem(quick = false, romanize = true).contains("romanization"))
    }
}
