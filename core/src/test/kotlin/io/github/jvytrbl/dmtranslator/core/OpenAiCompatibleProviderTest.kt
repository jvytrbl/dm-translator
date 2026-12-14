package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.translate.FreeDailyRequests
import io.github.jvytrbl.dmtranslator.core.translate.LlmRequest
import io.github.jvytrbl.dmtranslator.core.translate.ModelIds
import io.github.jvytrbl.dmtranslator.core.translate.ModelInfo
import io.github.jvytrbl.dmtranslator.core.translate.ModelListResult
import io.github.jvytrbl.dmtranslator.core.translate.ModelPrice
import io.github.jvytrbl.dmtranslator.core.translate.OpenAiCompatibleProvider
import io.github.jvytrbl.dmtranslator.core.translate.OpenAiSpec
import io.github.jvytrbl.dmtranslator.core.translate.OpenRouterIds
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.ProviderResult
import io.github.jvytrbl.dmtranslator.core.translate.ReasoningEffort
import io.github.jvytrbl.dmtranslator.core.translate.ResponseKind
import io.github.jvytrbl.dmtranslator.core.translate.TokenUsage
import io.github.jvytrbl.dmtranslator.core.translate.UsageSink
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class OpenAiCompatibleProviderTest {
    private val http = FakeHttp()
    private val ok = """{"choices":[{"message":{"role":"assistant","content":"{\"text\":\"hi\"}"}}],""" +
        """"usage":{"prompt_tokens":900,"completion_tokens":150,"total_tokens":1050,"completion_tokens_details":{"reasoning_tokens":40}}}"""

    private class RecordingSink : UsageSink {
        val calls = mutableListOf<Pair<ProviderId, TokenUsage?>>()
        override fun record(provider: ProviderId, usage: TokenUsage?) { calls += provider to usage }
    }

    @Test fun `Mistral posts to its chat endpoint with bearer auth, a json_schema answer and no extra fields`() = runTest {
        val p = OpenAiCompatibleProvider(OpenAiSpec.MISTRAL, http.client(), "mk-test", "mistral-saba-latest")
        http.enqueue(200, ok)
        assertEquals("{\"text\":\"hi\"}", (p.complete(LlmRequest("SYS", "USER", ResponseKind.OUTGOING)) as ProviderResult.Success).raw)
        val c = http.captured.single()
        assertEquals("api.mistral.ai", c.request.url.host)
        assertEquals("/v1/chat/completions", c.request.url.encodedPath)
        assertEquals("Bearer mk-test", c.request.header("Authorization"))
        val body = Json.parseToJsonElement(c.body).jsonObject
        assertEquals("mistral-saba-latest", body["model"]!!.jsonPrimitive.content)
        assertEquals("USER", body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content)
        val rf = body["response_format"]!!.jsonObject
        assertEquals("json_schema", rf["type"]!!.jsonPrimitive.content)
        assertEquals("outgoing_translation", rf["json_schema"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals(false, rf["json_schema"]!!.jsonObject["strict"]!!.jsonPrimitive.boolean)
        assertNull(body["provider"])
        assertNull(body["reasoning_effort"])
    }

    @Test fun `OpenRouter posts to its chat endpoint and only lets hosts that honour every parameter answer`() = runTest {
        val p = OpenAiCompatibleProvider(OpenAiSpec.OPENROUTER, http.client(), "or-test", "vendor/model:free")
        http.enqueue(200, ok)
        p.complete(LlmRequest("s", "u", ResponseKind.INCOMING))
        val c = http.captured.single()
        assertEquals("openrouter.ai", c.request.url.host)
        assertEquals("/api/v1/chat/completions", c.request.url.encodedPath)
        val body = Json.parseToJsonElement(c.body).jsonObject
        assertEquals(true, body["provider"]!!.jsonObject["require_parameters"]!!.jsonPrimitive.boolean)
        assertEquals("vendor/model:free", body["model"]!!.jsonPrimitive.content)
    }

    @Test fun `usage is recorded under the provider, with reasoning split out`() = runTest {
        val sink = RecordingSink()
        val p = OpenAiCompatibleProvider(OpenAiSpec.OPENROUTER, http.client(), "k", "vendor/model:free", sink)
        http.enqueue(200, ok)
        p.complete(LlmRequest("s", "u", ResponseKind.INCOMING))
        assertEquals(listOf(ProviderId.OPENROUTER to TokenUsage(input = 900, output = 110, thinking = 40)), sink.calls)
    }

    @Test fun `no key or no model chosen means not configured and nothing is sent`() = runTest {
        listOf(
            OpenAiCompatibleProvider(OpenAiSpec.MISTRAL, http.client(), "", "mistral-saba-latest"),
            OpenAiCompatibleProvider(OpenAiSpec.MISTRAL, http.client(), "k", ""),
        ).forEach {
            assertEquals(ProviderError.NOT_CONFIGURED, (it.complete(LlmRequest("s", "u", ResponseKind.INCOMING)) as ProviderResult.Failure).error)
        }
        assertTrue(http.captured.isEmpty())
    }

    @Test fun `429 maps to RATE_LIMITED so the backup provider takes over`() = runTest {
        val p = OpenAiCompatibleProvider(OpenAiSpec.OPENROUTER, http.client(), "k", "vendor/model:free")
        http.enqueue(429, "{}", mapOf("Retry-After" to "2"))
        val f = p.complete(LlmRequest("s", "u", ResponseKind.INCOMING)) as ProviderResult.Failure
        assertEquals(ProviderError.RATE_LIMITED, f.error)
        assertEquals(2_000L, f.retryAfterMs)
    }

    @Test fun `OpenRouter offers free and paid text-only models that accept a response format and have a real price`() = runTest {
        val p = OpenAiCompatibleProvider(OpenAiSpec.OPENROUTER, http.client(), "k", "x")
        http.enqueue(
            200,
            """{"data":[
              {"id":"a/free-structured:free","pricing":{"prompt":"0","completion":"0"},"architecture":{"output_modalities":["text"]},"supported_parameters":["response_format","temperature"]},
              {"id":"b/free-structured2:free","pricing":{"prompt":"0.0","completion":"0"},"architecture":{"output_modalities":["text"]},"supported_parameters":["structured_outputs"]},
              {"id":"c/paid","pricing":{"prompt":"0.000001","completion":"0.000002"},"architecture":{"output_modalities":["text"]},"supported_parameters":["response_format"]},
              {"id":"d/free-no-format:free","pricing":{"prompt":"0","completion":"0"},"architecture":{"output_modalities":["text"]},"supported_parameters":["temperature"]},
              {"id":"e/no-pricing","architecture":{"output_modalities":["text"]},"supported_parameters":["response_format"]},
              {"id":"f/music-preview","pricing":{"prompt":"0","completion":"0"},"architecture":{"output_modalities":["audio","text"]},"supported_parameters":["response_format"]},
              {"id":"g/no-architecture","pricing":{"prompt":"0","completion":"0"},"supported_parameters":["response_format"]},
              {"id":"openrouter/auto","pricing":{"prompt":"-1","completion":"-1"},"architecture":{"output_modalities":["text"]},"supported_parameters":["response_format"]}
            ]}""",
        )
        assertEquals(listOf("a/free-structured:free", "b/free-structured2:free", "c/paid"), (p.listModels() as ModelListResult.Ok).ids)
        // The list filtered by the account's privacy settings and provider preferences.
        assertEquals("/api/v1/models/user", http.captured.single().request.url.encodedPath)
    }

    @Test fun `OpenRouter reports each model's price per million tokens and whether it takes a thinking setting`() = runTest {
        val p = OpenAiCompatibleProvider(OpenAiSpec.OPENROUTER, http.client(), "k", "x")
        http.enqueue(
            200,
            """{"data":[
              {"id":"g/flash-lite","pricing":{"prompt":"0.00000025","completion":"0.0000015"},"architecture":{"output_modalities":["text"]},"supported_parameters":["response_format","reasoning"]},
              {"id":"m/free:free","pricing":{"prompt":"0","completion":"0"},"architecture":{"output_modalities":["text"]},"supported_parameters":["structured_outputs"]}
            ]}""",
        )
        val info = (p.listModels() as ModelListResult.Ok).info
        assertEquals(ModelInfo("g/flash-lite", ModelPrice(BigDecimal("0.25"), BigDecimal("1.5")), thinking = true), info["g/flash-lite"])
        assertTrue(info["m/free:free"]!!.price!!.free)
        assertFalse(info["m/free:free"]!!.thinking)
        assertFalse(info["g/flash-lite"]!!.price!!.free)
    }

    @Test fun `OpenRouter sends the chosen thinking effort, and nothing on Auto`() = runTest {
        for ((effort, wire) in listOf(ReasoningEffort.NONE to "none", ReasoningEffort.MINIMAL to "minimal", ReasoningEffort.LOW to "low", ReasoningEffort.MEDIUM to "medium")) {
            http.enqueue(200, ok)
            OpenAiCompatibleProvider(OpenAiSpec.OPENROUTER, http.client(), "k", "g/flash-lite", effort = effort)
                .complete(LlmRequest("s", "u", ResponseKind.INCOMING))
            val body = Json.parseToJsonElement(http.captured.last().body).jsonObject
            assertEquals(wire, body["reasoning"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
            assertEquals(true, body["provider"]!!.jsonObject["require_parameters"]!!.jsonPrimitive.boolean)
        }
        http.enqueue(200, ok)
        OpenAiCompatibleProvider(OpenAiSpec.OPENROUTER, http.client(), "k", "g/flash-lite").complete(LlmRequest("s", "u", ResponseKind.INCOMING))
        assertNull(Json.parseToJsonElement(http.captured.last().body).jsonObject["reasoning"])
    }

    @Test fun `Mistral never gets an OpenRouter thinking field`() = runTest {
        http.enqueue(200, ok)
        OpenAiCompatibleProvider(OpenAiSpec.MISTRAL, http.client(), "k", "mistral-saba-latest", effort = ReasoningEffort.LOW)
            .complete(LlmRequest("s", "u", ResponseKind.INCOMING))
        assertNull(Json.parseToJsonElement(http.captured.single().body).jsonObject["reasoning"])
    }

    @Test fun `402 means out of credit, not a bad request`() = runTest {
        val p = OpenAiCompatibleProvider(OpenAiSpec.OPENROUTER, http.client(), "k", "g/flash-lite")
        http.enqueue(402, "{}")
        assertEquals(ProviderError.NO_CREDIT, (p.complete(LlmRequest("s", "u", ResponseKind.INCOMING)) as ProviderResult.Failure).error)
    }

    @Test fun `OpenRouter ids - routing shortcuts point at the listed model, and free ones are recognised`() {
        assertEquals("g/flash-lite", OpenRouterIds.listed("g/flash-lite:nitro"))
        assertEquals("g/flash-lite", OpenRouterIds.listed("g/flash-lite:floor"))
        assertEquals("m/x:free", OpenRouterIds.listed("m/x:free"))
        assertEquals("g/flash-lite", OpenRouterIds.listed("g/flash-lite"))
        assertTrue(OpenRouterIds.isFree("m/x:free"))
        assertTrue(OpenRouterIds.isFree("openrouter/free"))
        assertFalse(OpenRouterIds.isFree("g/flash-lite"))
        assertFalse(OpenRouterIds.isFree("g/flash-lite:nitro"))
        assertFalse(OpenRouterIds.isFree(""))
    }

    @Test fun `OpenRouter accepts its latest aliases that start with a tilde, other providers don't`() {
        assertTrue(ModelIds.isValid(ProviderId.OPENROUTER, "~recursive/flint-latest:free"))
        assertTrue(ModelIds.isValid(ProviderId.OPENROUTER, "~google/gemini-flash-latest"))
        assertFalse(ModelIds.isValid(ProviderId.OPENROUTER, "~~x/y"))
        assertFalse(ModelIds.isValid(ProviderId.OPENROUTER, "~"))
        assertFalse(ModelIds.isValid(ProviderId.OPENROUTER, "~../etc"))
        assertFalse(ModelIds.isValid(ProviderId.GROQ, "~x/y"))
    }

    @Test fun `Mistral lists every model id from its models endpoint`() = runTest {
        val p = OpenAiCompatibleProvider(OpenAiSpec.MISTRAL, http.client(), "k", "x")
        http.enqueue(200, """{"object":"list","data":[{"id":"mistral-saba-latest"},{"id":"mistral-small-latest"}]}""")
        assertEquals(listOf("mistral-saba-latest", "mistral-small-latest"), (p.listModels() as ModelListResult.Ok).ids)
        assertEquals("/v1/models", http.captured.single().request.url.encodedPath)
    }

    @Test fun `model ids are checked per provider`() {
        assertTrue(ModelIds.isValid(ProviderId.OPENROUTER, "deepseek/some-model:free"))
        assertFalse(ModelIds.isValid(ProviderId.OPENROUTER, "../etc"))
        assertTrue(ModelIds.isValid(ProviderId.MISTRAL, "mistral-saba-latest"))
        assertFalse(ModelIds.isValid(ProviderId.MISTRAL, "a/b"))
        assertFalse(ModelIds.isValid(ProviderId.MISTRAL, ""))
    }

    @Test fun `OpenRouter key check reads today's free-model requests`() = runTest {
        val p = OpenAiCompatibleProvider(OpenAiSpec.OPENROUTER, http.client(), "or-test", "vendor/model:free")
        http.enqueue(200, """{"data":{"label":"x","limit":null,"free_model_daily_requests":{"limit":50,"remaining":38,"used":12}}}""")
        assertEquals(FreeDailyRequests(limit = 50, remaining = 38), p.freeDailyRequests())
        val c = http.captured.single()
        assertEquals("/api/v1/key", c.request.url.encodedPath)
        assertEquals("GET", c.request.method)
        assertEquals("Bearer or-test", c.request.header("Authorization"))
    }

    @Test fun `OpenRouter key check gives nothing on an error or a missing field`() = runTest {
        val p = OpenAiCompatibleProvider(OpenAiSpec.OPENROUTER, http.client(), "or-test", "vendor/model:free")
        http.enqueue(401, "{}")
        http.enqueue(200, """{"data":{"label":"x"}}""")
        assertNull(p.freeDailyRequests())
        assertNull(p.freeDailyRequests())
    }

    @Test fun `Mistral has no key check and sends nothing`() = runTest {
        val p = OpenAiCompatibleProvider(OpenAiSpec.MISTRAL, http.client(), "mk", "mistral-saba-latest")
        assertNull(p.freeDailyRequests())
        assertTrue(http.captured.isEmpty())
    }

    @Test fun `OpenRouter answers carry no rate info, since its headers are not read`() = runTest {
        val p = OpenAiCompatibleProvider(OpenAiSpec.OPENROUTER, http.client(), "or-test", "vendor/model:free")
        http.enqueue(200, ok, mapOf("x-ratelimit-remaining-requests" to "3"))
        assertNull((p.complete(LlmRequest("s", "u", ResponseKind.INCOMING)) as ProviderResult.Success).rate)
    }
}
