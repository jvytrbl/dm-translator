package io.github.jvytrbl.dmtranslator.core.detect

import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig

enum class SourceLang { AR, ZH, YUE, KO, JA }

enum class Script { ARABIC, CJK, KANA, HANGUL, LATIN, OTHER }

/** Letter counts per script. Digits, punctuation, marks and emoji are ignored. */
data class ScriptCounts(
    val arabic: Int,
    val cjk: Int,
    val latin: Int,
    val other: Int,
    val kana: Int = 0,
    val hangul: Int = 0,
) {
    val letters: Int get() = arabic + cjk + latin + other + kana + hangul

    fun share(script: Script): Double = share(setOf(script))

    fun share(scripts: Set<Script>): Double {
        if (letters == 0) return 0.0
        val n = scripts.sumOf { count(it) }
        return n.toDouble() / letters
    }

    fun count(script: Script): Int = when (script) {
        Script.ARABIC -> arabic
        Script.CJK -> cjk
        Script.KANA -> kana
        Script.HANGUL -> hangul
        Script.LATIN -> latin
        Script.OTHER -> other
    }
}

object Scripts {
    fun isArabicLetter(cp: Int): Boolean = Character.isLetter(cp) && (
        cp in 0x0600..0x06FF || cp in 0x0750..0x077F || cp in 0xFB50..0xFDFF || cp in 0xFE70..0xFEFF
        )

    /** Han ideographs (used by Chinese, Cantonese and Japanese kanji). */
    fun isCjkLetter(cp: Int): Boolean = cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF

    /** Hiragana, katakana (incl. phonetic extensions and half-width), plus the prolonged-sound mark. */
    fun isKana(cp: Int): Boolean = cp in 0x3041..0x309F || cp in 0x30A0..0x30FF || cp in 0x31F0..0x31FF || cp in 0xFF66..0xFF9F

    fun isHangul(cp: Int): Boolean = cp in 0xAC00..0xD7A3 || cp in 0x1100..0x11FF || cp in 0x3131..0x318E

    fun scriptOf(cp: Int): Script? {
        // Kana includes a few non-letter marks (e.g. ー), so it is checked before the letter test.
        if (isKana(cp)) return Script.KANA
        if (!Character.isLetter(cp)) return null
        return when {
            isArabicLetter(cp) -> Script.ARABIC
            isCjkLetter(cp) -> Script.CJK
            isHangul(cp) -> Script.HANGUL
            Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN -> Script.LATIN
            else -> Script.OTHER
        }
    }

    fun count(text: String): ScriptCounts {
        var ar = 0
        var zh = 0
        var la = 0
        var ot = 0
        var kana = 0
        var ko = 0
        text.codePoints().forEach { cp ->
            when (scriptOf(cp)) {
                Script.ARABIC -> ar++
                Script.CJK -> zh++
                Script.LATIN -> la++
                Script.OTHER -> ot++
                Script.KANA -> kana++
                Script.HANGUL -> ko++
                null -> Unit
            }
        }
        return ScriptCounts(ar, zh, la, ot, kana, ko)
    }
}

class LanguageDetector(private val config: ValidationConfig) {

    /** Returns the source language, or null if the text must not be sent to the model. */
    fun detect(text: String, arabiziEnabled: Boolean): SourceLang? {
        val counts = Scripts.count(text)
        val eastAsian = counts.cjk + counts.kana
        if (counts.arabic > 0 || eastAsian > 0 || counts.hangul > 0) {
            return when {
                counts.arabic >= eastAsian && counts.arabic >= counts.hangul -> SourceLang.AR
                counts.hangul > eastAsian -> SourceLang.KO
                counts.kana > 0 -> SourceLang.JA
                isCantonese(text) -> SourceLang.YUE
                else -> SourceLang.ZH
            }
        }
        if (arabiziEnabled && looksLikeArabizi(text)) return SourceLang.AR
        return null
    }

    /** Han text with characters that written Cantonese uses and Mandarin does not. */
    private fun isCantonese(text: String): Boolean = text.codePoints().anyMatch { it in CANTONESE_CHARS }

    private fun looksLikeArabizi(text: String): Boolean {
        val tokens = text.lowercase().split(TOKEN_SPLIT).filter { it.isNotEmpty() }
        val hits = tokens.count { t ->
            !ENGLISH_NUMERIC.matches(t) && (ARABIZI_DIGIT_WORD.matches(t) || t in ARABIZI_WORDS)
        }
        return hits >= config.arabiziMinTokenHits
    }

    private companion object {
        val CANTONESE_CHARS: Set<Int> = "嘅咗喺唔啲嘢冇佢哋嚟噉乜睇啱嗰㗎喎囉嘞咩啩俾搵諗攰揸嚿冚嘥".codePoints().toArray().toSet()
        val TOKEN_SPLIT = Regex("[^a-z0-9']+")
        // A word with an Arabizi digit (2,3,5,6,7,8,9) touching letters, with at least two letters.
        val ARABIZI_DIGIT_WORD = Regex("^(?=(?:.*[a-z]){2})[a-z]*[2356789][a-z']+[a-z2356789']*$|^[a-z]+[2356789][a-z]*$")
        val ENGLISH_NUMERIC = Regex("^\\d+(st|nd|rd|th|am|pm|k|m|s|x|h|min|hrs?|g|kg|km|cm|mm)$|^[a-z]\\d$|^b4$|^gr8$|^l8r$|^m8$")
        val ARABIZI_WORDS = setOf(
            "wallah", "walla", "yalla", "yallah", "inshallah", "insha'allah", "mashallah", "habibi", "habibti",
            "shlonak", "shlonik", "shlonich", "wesh", "wsh", "khalas", "akhi", "ukhti", "hala", "zain", "zein",
            "mara", "marra", "abshir", "abshr", "ya3ni", "yani", "ya3ny", "kefak", "kifak", "kaifak", "keefak",
            "shlon", "shno", "ana", "enta", "enti", "inta", "inti", "mafi", "ahlan", "marhaba", "tamam",
        )
    }
}
