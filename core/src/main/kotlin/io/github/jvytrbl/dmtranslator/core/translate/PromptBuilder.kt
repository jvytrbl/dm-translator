package io.github.jvytrbl.dmtranslator.core.translate

import io.github.jvytrbl.dmtranslator.core.validate.SentMessage
import io.github.jvytrbl.dmtranslator.core.validate.ValidationFailure
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

class PromptBuilder {

    @Serializable
    private class PromptMessage(val id: String, val text: String)

    /** [context]: earlier lines on the same screen, oldest first, for understanding only. */
    fun incomingUser(sent: List<SentMessage>, correction: ValidationFailure? = null, context: List<String> = emptyList()): String {
        val payload = sent.map { PromptMessage(it.id, neutralizeTags(it.text)) }
        val array = json.encodeToString(ListSerializer(PromptMessage.serializer()), payload)
        val sb = StringBuilder()
        if (context.isNotEmpty()) {
            val lines = json.encodeToString(ListSerializer(String.serializer()), context.map(::neutralizeTags))
            sb.append("Earlier lines on the same screen, for understanding only (do not translate):\n")
                .append("<context>\n").append(lines).append("\n</context>\n\n")
        }
        sb.append("Translate every message in the block below.\n")
            .append("<messages>\n").append(array).append("\n</messages>")
        correction?.let { sb.append("\n\n").append(Prompts.incomingCorrection(it.toCorrection())) }
        return sb.toString()
    }

    /** The friend's recent messages as data, oldest first; ids are positional and carry no meaning. */
    fun suggestUser(recent: List<String>, target: TargetLang, correction: ValidationFailure? = null): String {
        val payload = recent.mapIndexed { i, t -> PromptMessage("f${i + 1}", neutralizeTags(t)) }
        val array = json.encodeToString(ListSerializer(PromptMessage.serializer()), payload)
        val sb = StringBuilder()
            .append("Suggest replies to the last message in the block below.\n")
            .append("<messages>\n").append(array).append("\n</messages>")
        correction?.let { sb.append("\n\n").append(Prompts.suggestCorrection(it.toCorrection(), target)) }
        return sb.toString()
    }

    fun outgoingUser(text: String, target: TargetLang = TargetLang.GULF_ARABIC, correction: ValidationFailure? = null): String {
        val sb = StringBuilder()
            .append("<message>\n").append(neutralizeTags(text)).append("\n</message>")
        correction?.let { sb.append("\n\n").append(Prompts.outgoingCorrection(it.toCorrection(), target)) }
        return sb.toString()
    }

    private fun ValidationFailure.toCorrection(): CorrectionReason = when (this) {
        ValidationFailure.MALFORMED_JSON -> CorrectionReason.MALFORMED_JSON
        ValidationFailure.ID_MISMATCH -> CorrectionReason.ID_MISMATCH
        ValidationFailure.BLANK_TRANSLATION -> CorrectionReason.BLANK_TRANSLATION
        ValidationFailure.WRONG_SCRIPT -> CorrectionReason.WRONG_SCRIPT
    }

    private companion object {
        val json = Json { prettyPrint = false }

        /** Turns any <message(s)> / <context> look-alike (or closing tag) into harmless angle quotes. "<3" is untouched. */
        val TAG = Regex("<(\\s*/?\\s*(?:messages?|context)\\s*)>", RegexOption.IGNORE_CASE)

        fun neutralizeTags(text: String): String = TAG.replace(text) { "‹" + it.groupValues[1] + "›" }
    }
}
