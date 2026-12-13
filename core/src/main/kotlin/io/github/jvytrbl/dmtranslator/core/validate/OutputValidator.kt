package io.github.jvytrbl.dmtranslator.core.validate

import io.github.jvytrbl.dmtranslator.core.config.Direction
import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import io.github.jvytrbl.dmtranslator.core.detect.Script
import io.github.jvytrbl.dmtranslator.core.detect.Scripts
import io.github.jvytrbl.dmtranslator.core.detect.SourceLang
import io.github.jvytrbl.dmtranslator.core.translate.IncomingResponseDto
import io.github.jvytrbl.dmtranslator.core.translate.OutgoingResponseDto
import io.github.jvytrbl.dmtranslator.core.translate.Schemas
import io.github.jvytrbl.dmtranslator.core.translate.SuggestResponseDto
import io.github.jvytrbl.dmtranslator.core.translate.TargetLang
import kotlinx.serialization.SerializationException

/** One message as it was sent to the model, under a generated id. */
class SentMessage internal constructor(val id: String, val text: String, val source: SourceLang) {
    override fun toString(): String = "SentMessage(id=$id, len=${text.length}, source=$source)"
}

/** Hard failures: the result is never shown. */
enum class ValidationFailure { MALFORMED_JSON, ID_MISMATCH, BLANK_TRANSLATION, WRONG_SCRIPT }

/** Soft flags: the result is shown, with a marker. */
enum class SoftFlag { LENGTH_RATIO, NOT_LIKELY_ENGLISH }

/** Only [OutputValidator] can construct this, so only validated output can reach the UI. */
class ValidatedIncoming internal constructor(
    val id: String,
    val translation: String,
    val slangNotes: List<String>,
    val tone: String?,
    val alternative: String?,
    val flags: Set<SoftFlag>,
    /** How to pronounce the original, in Latin letters; null when not requested or not valid. */
    val romanization: String? = null,
) {
    val ambiguous: Boolean get() = alternative != null

    override fun toString(): String =
        "ValidatedIncoming(id=$id, notes=${slangNotes.size}, tone=${tone != null}, ambiguous=$ambiguous, romanized=${romanization != null}, flags=$flags)"
}

/** Both inputs are validated, so the combination is too: the quick translation plus the detailed notes. */
internal fun ValidatedIncoming.withNotesFrom(details: ValidatedIncoming): ValidatedIncoming =
    ValidatedIncoming(id, translation, details.slangNotes, tone, alternative, flags, romanization ?: details.romanization)

/** One suggested reply: [text] in the target language, [meaning] in English. Only [OutputValidator] builds these. */
class ValidatedSuggestion internal constructor(val text: String, val meaning: String) {
    override fun toString(): String = "ValidatedSuggestion(len=${text.length}, meaningLen=${meaning.length})"
}

sealed interface SuggestValidation {
    class Valid internal constructor(val replies: List<ValidatedSuggestion>) : SuggestValidation {
        override fun toString(): String = "Valid(${replies.size})"
    }

    data class Rejected(val reason: ValidationFailure) : SuggestValidation
}

/** Only [OutputValidator] can construct this. */
class ValidatedOutgoing internal constructor(val text: String, val flags: Set<SoftFlag>) {
    override fun toString(): String = "ValidatedOutgoing(len=${text.length}, flags=$flags)"
}

sealed interface IncomingValidation {
    data class BatchRejected(val reason: ValidationFailure) : IncomingValidation

    class Checked internal constructor(
        val valid: Map<String, ValidatedIncoming>,
        val rejected: Map<String, ValidationFailure>,
    ) : IncomingValidation {
        override fun toString(): String = "Checked(valid=${valid.keys}, rejected=$rejected)"
    }
}

sealed interface OutgoingValidation {
    class Valid internal constructor(val result: ValidatedOutgoing) : OutgoingValidation {
        override fun toString(): String = "Valid($result)"
    }

    data class Rejected(val reason: ValidationFailure) : OutgoingValidation
}

class OutputValidator(private val config: ValidationConfig) {

    fun validateIncoming(raw: String, sent: List<SentMessage>): IncomingValidation {
        val dto = try {
            Schemas.strictJson.decodeFromString(IncomingResponseDto.serializer(), unwrapFence(raw))
        } catch (_: SerializationException) {
            return IncomingValidation.BatchRejected(ValidationFailure.MALFORMED_JSON)
        } catch (_: IllegalArgumentException) {
            return IncomingValidation.BatchRejected(ValidationFailure.MALFORMED_JSON)
        }

        val returnedIds = dto.items.map { it.id }
        val sentIds = sent.map { it.id }
        if (returnedIds.size != returnedIds.toSet().size || returnedIds.toSet() != sentIds.toSet()) {
            return IncomingValidation.BatchRejected(ValidationFailure.ID_MISMATCH)
        }

        val byId = sent.associateBy { it.id }
        val valid = LinkedHashMap<String, ValidatedIncoming>()
        val rejected = LinkedHashMap<String, ValidationFailure>()
        for (item in dto.items) {
            val source = byId.getValue(item.id)
            val translation = stripFiller(item.translation)
            val failure = when {
                translation.isBlank() -> ValidationFailure.BLANK_TRANSLATION
                !meetsScript(translation, Script.LATIN) -> ValidationFailure.WRONG_SCRIPT
                else -> null
            }
            if (failure != null) {
                rejected[item.id] = failure
                continue
            }
            val direction = when (source.source) {
                SourceLang.AR -> Direction.AR_TO_EN
                SourceLang.ZH, SourceLang.YUE -> Direction.ZH_TO_EN
                SourceLang.KO -> Direction.KO_TO_EN
                SourceLang.JA -> Direction.JA_TO_EN
            }
            val flags = buildSet {
                if (!lengthRatioOk(source.text, translation, direction)) add(SoftFlag.LENGTH_RATIO)
                if (!looksEnglish(translation)) add(SoftFlag.NOT_LIKELY_ENGLISH)
            }
            valid[item.id] = ValidatedIncoming(
                id = item.id,
                translation = translation,
                slangNotes = cleanNotes(item.slangNotes),
                tone = cleanTone(item.tone),
                alternative = if (item.ambiguous) cleanAlternative(item.alternative) else null,
                flags = flags,
                romanization = cleanRomanization(item.romanization),
            )
        }
        return IncomingValidation.Checked(valid, rejected)
    }

    fun validateOutgoing(raw: String, sourceText: String, target: TargetLang): OutgoingValidation {
        val dto = try {
            Schemas.strictJson.decodeFromString(OutgoingResponseDto.serializer(), unwrapFence(raw))
        } catch (_: SerializationException) {
            return OutgoingValidation.Rejected(ValidationFailure.MALFORMED_JSON)
        } catch (_: IllegalArgumentException) {
            return OutgoingValidation.Rejected(ValidationFailure.MALFORMED_JSON)
        }
        val text = stripFiller(dto.text)
        if (text.isBlank()) return OutgoingValidation.Rejected(ValidationFailure.BLANK_TRANSLATION)
        if (!meetsScript(text, target.scripts())) return OutgoingValidation.Rejected(ValidationFailure.WRONG_SCRIPT)
        val flags = if (lengthRatioOk(sourceText, text, target.direction())) emptySet() else setOf(SoftFlag.LENGTH_RATIO)
        return OutgoingValidation.Valid(ValidatedOutgoing(text, flags))
    }

    /** Keeps each reply only if it is in the target script, has an English meaning, and has no links. */
    fun validateSuggestions(raw: String, target: TargetLang): SuggestValidation {
        val dto = try {
            Schemas.strictJson.decodeFromString(SuggestResponseDto.serializer(), unwrapFence(raw))
        } catch (_: SerializationException) {
            return SuggestValidation.Rejected(ValidationFailure.MALFORMED_JSON)
        } catch (_: IllegalArgumentException) {
            return SuggestValidation.Rejected(ValidationFailure.MALFORMED_JSON)
        }
        val replies = dto.replies.map { stripFiller(it.text) to stripFiller(it.meaning) }
        if (replies.none { (text, meaning) -> text.isNotBlank() && meaning.isNotBlank() }) {
            return SuggestValidation.Rejected(ValidationFailure.BLANK_TRANSLATION)
        }
        val valid = replies.asSequence()
            .filter { (text, meaning) ->
                text.isNotBlank() && meaning.isNotBlank() &&
                    text.codePointCount(0, text.length) <= config.maxSuggestionChars &&
                    meaning.length <= config.maxSuggestionMeaningChars &&
                    !LINK.containsMatchIn(text) && !LINK.containsMatchIn(meaning) &&
                    meetsScript(text, target.scripts()) && meetsScript(meaning, setOf(Script.LATIN))
            }
            .distinctBy { it.first }
            .take(config.suggestionCount)
            .map { (text, meaning) -> ValidatedSuggestion(text, meaning) }
            .toList()
        return if (valid.isEmpty()) SuggestValidation.Rejected(ValidationFailure.WRONG_SCRIPT) else SuggestValidation.Valid(valid)
    }

    private fun TargetLang.scripts(): Set<Script> = when (this) {
        TargetLang.GULF_ARABIC -> setOf(Script.ARABIC)
        TargetLang.MANDARIN, TargetLang.CANTONESE -> setOf(Script.CJK)
        TargetLang.KOREAN -> setOf(Script.HANGUL)
        TargetLang.JAPANESE -> setOf(Script.CJK, Script.KANA)
    }

    private fun TargetLang.direction(): Direction = when (this) {
        TargetLang.GULF_ARABIC -> Direction.EN_TO_AR
        TargetLang.MANDARIN, TargetLang.CANTONESE -> Direction.EN_TO_ZH
        TargetLang.KOREAN -> Direction.EN_TO_KO
        TargetLang.JAPANESE -> Direction.EN_TO_JA
    }

    // --- rules ---

    private fun meetsScript(text: String, script: Script): Boolean = meetsScript(text, setOf(script))

    private fun meetsScript(text: String, scripts: Set<Script>): Boolean {
        val counts = Scripts.count(text)
        if (counts.letters == 0) return false
        return counts.share(scripts) >= config.scriptRatioThreshold
    }

    private fun lengthRatioOk(source: String, translation: String, direction: Direction): Boolean {
        val srcLen = source.codePointCount(0, source.length)
        val outLen = translation.codePointCount(0, translation.length)
        if (srcLen == 0) return false
        val range = if (srcLen <= config.shortInputMaxChars) config.shortInputLengthRatio else config.lengthRatio.getValue(direction)
        return (outLen.toDouble() / srcLen) in range
    }

    private fun looksEnglish(text: String): Boolean {
        val words = WORD.findAll(text.lowercase()).map { it.value }.toList()
        if (words.size < config.englishCheckMinWords) return true
        val hits = words.count { it in ENGLISH_FUNCTION_WORDS }
        return hits.toDouble() / words.size >= config.englishFunctionWordMinShare
    }

    private fun cleanNotes(notes: List<String>): List<String> = notes.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && it.length <= config.maxSlangNoteChars && Scripts.count(it).latin > 0 }
        .take(config.maxSlangNotes)
        .toList()

    private fun cleanTone(tone: String): String? {
        val t = tone.trim().lowercase()
        return t.takeIf { it.length <= config.maxToneChars && TONE.matches(it) }
    }

    private fun cleanAlternative(alt: String?): String? {
        val a = alt?.let(::stripFiller) ?: return null
        return a.takeIf { it.isNotBlank() && meetsScript(it, Script.LATIN) }
    }

    private fun cleanRomanization(text: String?): String? {
        val r = text?.let(::stripFiller) ?: return null
        return r.takeIf { it.isNotBlank() && it.length <= config.maxRomanizationChars && meetsScript(it, Script.LATIN) }
    }

    private companion object {
        val LINK = Regex("(?i)https?://|www\\.|\\b[a-z0-9-]+\\.(com|net|org|io|me|ly|gg)\\b")
        val WORD = Regex("[\\p{L}']+")
        val TONE = Regex("^[a-z]+(-[a-z]+)?$")
        val FENCE = Regex("^```[a-zA-Z]*\\s*([\\s\\S]*?)\\s*```$")
        val PREAMBLE = Regex(
            "^(?:(?:sure|okay|ok)[,!.]?\\s*)?(?:here(?:'s| is) (?:the |your |my )?(?:english |arabic |chinese )?translation[^:\\n]{0,40}:" +
                "|(?:english |arabic |chinese )?translation\\s*:|translated(?: text)?\\s*:)\\s*",
            RegexOption.IGNORE_CASE,
        )
        val QUOTE_PAIRS = listOf('"' to '"', '\'' to '\'', '“' to '”', '‘' to '’', '«' to '»', '「' to '」', '『' to '』')

        val ENGLISH_FUNCTION_WORDS = setOf(
            "the", "a", "an", "i", "i'm", "im", "you", "you're", "your", "it", "it's", "its", "is", "are", "was", "were", "be",
            "to", "of", "and", "in", "on", "at", "for", "with", "that", "this", "my", "me", "we", "he", "she", "they", "them",
            "so", "not", "don't", "just", "do", "what", "but", "or", "if", "all", "have", "has", "can", "will", "no", "yes",
            "like", "how", "why", "who", "there", "here", "up", "out", "about", "too", "very", "u", "ur",
        )

        fun unwrapFence(raw: String): String {
            val t = raw.trim()
            return FENCE.matchEntire(t)?.groupValues?.get(1) ?: t
        }

        fun stripFiller(text: String): String {
            var t = text.trim()
            repeat(3) {
                val before = t
                t = PREAMBLE.replaceFirst(t, "").trim()
                for ((open, close) in QUOTE_PAIRS) {
                    if (t.length >= 2 && t.first() == open && t.last() == close) {
                        t = t.substring(1, t.length - 1).trim()
                        break
                    }
                }
                if (t == before) return t
            }
            return t
        }
    }
}
