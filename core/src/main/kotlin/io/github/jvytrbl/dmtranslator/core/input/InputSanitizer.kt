package io.github.jvytrbl.dmtranslator.core.input

import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import java.text.Normalizer

class SanitizedText(val text: String, val truncated: Boolean) {
    override fun toString(): String = "SanitizedText(len=${text.length}, truncated=$truncated)"
}

class InputSanitizer(private val config: ValidationConfig) {

    fun sanitize(raw: String?, maxCodePoints: Int = config.maxMessageChars): SanitizedText? {
        if (raw.isNullOrEmpty()) return null
        val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC)
        val cps = nfc.codePoints().toArray()

        val kept = StringBuilder(nfc.length)
        var lastWasSpace = true
        for (i in cps.indices) {
            val cp = cps[i]
            when {
                cp == '\n'.code || cp == '\r'.code || cp == '\t'.code || Character.isWhitespace(cp) || Character.isSpaceChar(cp) -> {
                    if (!lastWasSpace) {
                        kept.append(' ')
                        lastWasSpace = true
                    }
                }
                cp == ZWJ -> {
                    val prev = cps.getOrNull(i - 1)
                    val next = cps.getOrNull(i + 1)
                    if (prev != null && next != null && isEmojiPart(prev) && isEmojiPart(next)) {
                        kept.appendCodePoint(cp)
                        lastWasSpace = false
                    }
                }
                isDropped(cp) -> Unit
                else -> {
                    kept.appendCodePoint(cp)
                    lastWasSpace = false
                }
            }
        }

        val cleaned = kept.toString().trim()
        if (cleaned.isEmpty()) return null

        val count = cleaned.codePointCount(0, cleaned.length)
        if (count <= maxCodePoints) return SanitizedText(cleaned, truncated = false)
        val end = cleaned.offsetByCodePoints(0, maxCodePoints)
        return SanitizedText(cleaned.substring(0, end).trimEnd(), truncated = true)
    }

    private fun isDropped(cp: Int): Boolean {
        if (cp in 0xD800..0xDFFF) return true // unpaired surrogate
        return when (Character.getType(cp).toByte()) {
            Character.CONTROL, Character.FORMAT -> true // Cc and Cf: zero-width, bidi, tags, BOM
            Character.UNASSIGNED -> true
            else -> false
        }
    }

    private fun isEmojiPart(cp: Int): Boolean =
        cp in 0x1F000..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in 0x2300..0x23FF ||
            cp in 0x2B00..0x2BFF ||
            cp == 0xFE0F ||
            cp in 0x1F3FB..0x1F3FF

    private companion object {
        const val ZWJ = 0x200D
    }
}
