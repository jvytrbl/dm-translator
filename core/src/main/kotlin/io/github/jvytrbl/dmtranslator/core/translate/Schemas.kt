package io.github.jvytrbl.dmtranslator.core.translate

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

@Serializable
enum class SourceLangDto {
    @SerialName("ar") AR,
    @SerialName("zh") ZH,
    @SerialName("yue") YUE,
    @SerialName("ko") KO,
    @SerialName("ja") JA,
    @SerialName("other") OTHER,
}

/**
 * Every core field is required: a missing one is a decode error. The one exception is the
 * cosmetic [romanization], which may be missing (treated as null) so it can never sink a translation.
 */
@Serializable
internal class IncomingItemDto(
    val id: String,
    @SerialName("source_lang") val sourceLang: SourceLangDto,
    val translation: String,
    @SerialName("slang_notes") val slangNotes: List<String>,
    val tone: String,
    val ambiguous: Boolean,
    val alternative: String?,
    val romanization: String? = null,
)

@Serializable
internal class IncomingResponseDto(val items: List<IncomingItemDto>)

@Serializable
internal class OutgoingResponseDto(val text: String)

@Serializable
internal class SuggestionDto(val text: String, val meaning: String)

@Serializable
internal class SuggestResponseDto(val replies: List<SuggestionDto>)

internal object Schemas {

    /** Strict decoder for model output: unknown keys, missing keys and type coercion are all errors. */
    val strictJson: Json = Json {
        ignoreUnknownKeys = false
        isLenient = false
        coerceInputValues = false
        explicitNulls = true
    }

    /** Lenient decoder for provider envelopes, which gain new fields over time. */
    val envelopeJson: Json = Json { ignoreUnknownKeys = true }

    private val INCOMING_FIELDS = listOf("id", "source_lang", "translation", "slang_notes", "tone", "ambiguous", "alternative", "romanization")
    private val SOURCE_LANGS = listOf("ar", "zh", "yue", "ko", "ja", "other")

    /** Gemini responseSchema: OpenAPI 3.0 subset (uppercase types, nullable, format enum). */
    val geminiIncoming: JsonObject = buildJsonObject {
        put("type", "OBJECT")
        putJsonObject("properties") {
            putJsonObject("items") {
                put("type", "ARRAY")
                putJsonObject("items") {
                    put("type", "OBJECT")
                    putJsonObject("properties") {
                        putJsonObject("id") { put("type", "STRING") }
                        putJsonObject("source_lang") {
                            put("type", "STRING")
                            put("format", "enum")
                            putJsonArray("enum") { SOURCE_LANGS.forEach { add(it) } }
                        }
                        putJsonObject("translation") { put("type", "STRING") }
                        putJsonObject("slang_notes") { put("type", "ARRAY"); putJsonObject("items") { put("type", "STRING") } }
                        putJsonObject("tone") { put("type", "STRING") }
                        putJsonObject("ambiguous") { put("type", "BOOLEAN") }
                        putJsonObject("alternative") { put("type", "STRING"); put("nullable", true) }
                        putJsonObject("romanization") { put("type", "STRING"); put("nullable", true) }
                    }
                    put("required", buildJsonArray { INCOMING_FIELDS.forEach { add(it) } })
                    put("propertyOrdering", buildJsonArray { INCOMING_FIELDS.forEach { add(it) } })
                }
            }
        }
        putJsonArray("required") { add("items") }
    }

    val geminiOutgoing: JsonObject = buildJsonObject {
        put("type", "OBJECT")
        putJsonObject("properties") { putJsonObject("text") { put("type", "STRING") } }
        putJsonArray("required") { add("text") }
    }

    /** Groq json_schema: standard JSON Schema. */
    val groqIncoming: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("items") {
                put("type", "array")
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("id") { put("type", "string") }
                        putJsonObject("source_lang") { put("type", "string"); putJsonArray("enum") { SOURCE_LANGS.forEach { add(it) } } }
                        putJsonObject("translation") { put("type", "string") }
                        putJsonObject("slang_notes") { put("type", "array"); putJsonObject("items") { put("type", "string") } }
                        putJsonObject("tone") { put("type", "string") }
                        putJsonObject("ambiguous") { put("type", "boolean") }
                        putJsonObject("alternative") { putJsonArray("type") { add("string"); add("null") } }
                        putJsonObject("romanization") { putJsonArray("type") { add("string"); add("null") } }
                    }
                    put("required", buildJsonArray { INCOMING_FIELDS.forEach { add(it) } })
                    put("additionalProperties", false)
                }
            }
        }
        putJsonArray("required") { add("items") }
        put("additionalProperties", false)
    }

    val groqOutgoing: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { putJsonObject("text") { put("type", "string") } }
        putJsonArray("required") { add("text") }
        put("additionalProperties", false)
    }

    val geminiSuggest: JsonObject = buildJsonObject {
        put("type", "OBJECT")
        putJsonObject("properties") {
            putJsonObject("replies") {
                put("type", "ARRAY")
                putJsonObject("items") {
                    put("type", "OBJECT")
                    putJsonObject("properties") {
                        putJsonObject("text") { put("type", "STRING") }
                        putJsonObject("meaning") { put("type", "STRING") }
                    }
                    putJsonArray("required") { add("text"); add("meaning") }
                    putJsonArray("propertyOrdering") { add("text"); add("meaning") }
                }
            }
        }
        putJsonArray("required") { add("replies") }
    }

    val groqSuggest: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("replies") {
                put("type", "array")
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("text") { put("type", "string") }
                        putJsonObject("meaning") { put("type", "string") }
                    }
                    putJsonArray("required") { add("text"); add("meaning") }
                    put("additionalProperties", false)
                }
            }
        }
        putJsonArray("required") { add("replies") }
        put("additionalProperties", false)
    }

    fun gemini(kind: ResponseKind): JsonObject = when (kind) {
        ResponseKind.INCOMING -> geminiIncoming
        ResponseKind.OUTGOING -> geminiOutgoing
        ResponseKind.SUGGEST -> geminiSuggest
    }

    fun groq(kind: ResponseKind): Pair<String, JsonObject> = when (kind) {
        ResponseKind.INCOMING -> "incoming_translation" to groqIncoming
        ResponseKind.OUTGOING -> "outgoing_translation" to groqOutgoing
        ResponseKind.SUGGEST -> "reply_suggestions" to groqSuggest
    }
}
