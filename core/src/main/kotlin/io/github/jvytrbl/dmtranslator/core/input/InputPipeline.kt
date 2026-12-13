package io.github.jvytrbl.dmtranslator.core.input

import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import io.github.jvytrbl.dmtranslator.core.detect.LanguageDetector
import io.github.jvytrbl.dmtranslator.core.detect.SourceLang

/**
 * A message that passed sanitizing and the language gate. Only [InputPipeline] can create one,
 * so the translation service cannot receive unchecked text.
 */
class IncomingCandidate internal constructor(
    val text: String,
    val truncated: Boolean,
    val source: SourceLang,
) {
    /** Stable key for caches: the sanitized text itself. */
    val key: String get() = text

    override fun toString(): String = "IncomingCandidate(len=${text.length}, source=$source, truncated=$truncated)"
}

sealed interface OutgoingInput {
    class Ok internal constructor(val text: String) : OutgoingInput {
        override fun toString(): String = "OutgoingInput.Ok(len=${text.length})"
    }

    data object Empty : OutgoingInput

    data class TooLong(val maxChars: Int) : OutgoingInput
}

class InputPipeline(
    private val config: ValidationConfig,
    private val sanitizer: InputSanitizer = InputSanitizer(config),
    private val detector: LanguageDetector = LanguageDetector(config),
) {

    /** Sanitize, re-run the language gate on the cleaned text, and drop duplicates. Order is preserved. */
    fun prepareIncoming(raw: List<String?>, arabiziEnabled: Boolean): List<IncomingCandidate> {
        val seen = HashSet<String>()
        val out = ArrayList<IncomingCandidate>()
        for (r in raw) {
            val clean = sanitizer.sanitize(r) ?: continue
            val lang = detector.detect(clean.text, arabiziEnabled) ?: continue
            if (seen.add(clean.text)) out += IncomingCandidate(clean.text, clean.truncated, lang)
        }
        return out
    }

    /**
     * Every readable line on screen, in order, sanitized like incoming text but with no language gate:
     * background for translation. Candidates' keys match these lines exactly.
     */
    fun prepareContext(raw: List<String?>): List<String> =
        raw.mapNotNull { r -> sanitizer.sanitize(r)?.text?.takeIf { t -> t.length >= 2 && t.any { it.isLetter() } } }

    /** Outgoing text is never truncated: cutting a reply silently would change its meaning. */
    fun prepareOutgoing(raw: String?): OutgoingInput {
        val clean = sanitizer.sanitize(raw, maxCodePoints = Int.MAX_VALUE) ?: return OutgoingInput.Empty
        val length = clean.text.codePointCount(0, clean.text.length)
        if (length > config.maxOutgoingChars) return OutgoingInput.TooLong(config.maxOutgoingChars)
        return OutgoingInput.Ok(clean.text)
    }
}
