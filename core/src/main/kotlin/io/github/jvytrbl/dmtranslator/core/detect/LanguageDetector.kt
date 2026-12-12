package io.github.jvytrbl.dmtranslator.core.detect

import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig

enum class SourceLang { AR, ZH }

enum class Script { ARABIC, CJK, LATIN, OTHER }

/** Letter counts per script. Digits, punctuation, marks and emoji are ignored. */
data class ScriptCounts(val arabic: Int, val cjk: Int, val latin: Int, val other: Int) {
    val letters: Int get() = arabic + cjk + latin + other

    fun share(script: Script): Double {
        if (letters == 0) return 0.0
        val n = when (script) {
            Script.ARABIC -> arabic
            Script.CJK -> cjk
            Script.LATIN -> latin
            Script.OTHER -> other
        }
        return n.toDouble() / letters
    }
}

object Scripts {
    fun isArabicLetter(cp: Int): Boolean = Character.isLetter(cp) && (
        cp in 0x0600..0x06FF || cp in 0x0750..0x077F || cp in 0xFB50..0xFDFF || cp in 0xFE70..0xFEFF
        )

    fun isCjkLetter(cp: Int): Boolean = cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF

    fun scriptOf(cp: Int): Script? {
        if (!Character.isLetter(cp)) return null
        return when {
            isArabicLetter(cp) -> Script.ARABIC
            isCjkLetter(cp) -> Script.CJK
            Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN -> Script.LATIN
            else -> Script.OTHER
        }
    }

    fun count(text: String): ScriptCounts {
        var ar = 0
        var zh = 0
        var la = 0
        var ot = 0
        text.codePoints().forEach { cp ->
            when (scriptOf(cp)) {
                Script.ARABIC -> ar++
                Script.CJK -> zh++
                Script.LATIN -> la++
                Script.OTHER -> ot++
                null -> Unit
            }
        }
        return ScriptCounts(ar, zh, la, ot)
    }
}

class LanguageDetector(private val config: ValidationConfig) {

    /** Returns the source language, or null if the text must not be sent to the model. */
    fun detect(text: String, arabiziEnabled: Boolean): SourceLang? {
        val counts = Scripts.count(text)
        if (counts.arabic > 0 || counts.cjk > 0) {
            return if (counts.arabic >= counts.cjk) SourceLang.AR else SourceLang.ZH
        }
        if (arabiziEnabled && looksLikeArabizi(text)) return SourceLang.AR
        return null
    }

    private fun looksLikeArabizi(text: String): Boolean {
        val tokens = text.lowercase().split(TOKEN_SPLIT).filter { it.isNotEmpty() }
        val hits = tokens.count { t ->
            !ENGLISH_NUMERIC.matches(t) && (ARABIZI_DIGIT_WORD.matches(t) || t in ARABIZI_WORDS)
        }
        return hits >= config.arabiziMinTokenHits
    }

    private companion object {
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
