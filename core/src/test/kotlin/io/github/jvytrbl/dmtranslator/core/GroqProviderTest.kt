package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.translate.GroqEffort
import io.github.jvytrbl.dmtranslator.core.translate.GroqProvider
import io.github.jvytrbl.dmtranslator.core.translate.LlmRequest
import io.github.jvytrbl.dmtranslator.core.translate.ModelListResult
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.ProviderResult
import io.github.jvytrbl.dmtranslator.core.translate.ResponseKind
import io.github.jvytrbl.dmtranslator.core.translate.TokenUsage
import io.github.jvytrbl.dmtranslator.core.translate.UsageSink
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.boolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GroqProviderTest {
    private val http = FakeHttp()
    private val provider = GroqProvider(http.client(), apiKey = "gsk-test", model = "openai/gpt-oss-20b")

    @Test fun `request targets the OpenAI-compatible chat endpoint with bearer auth and json_schema`() = runTest {
        http.enqueue(200, """{"id":"x","choices":[{"index":0,"message":{"role":"assistant","content":"{\"text\":\"hi\"}"},"finish_reason":"stop"}]}""")
        val r = provider.complete(LlmRequest("SYS", "USER", ResponseKind.OUTGOING)) as ProviderResult.Success
        assertEquals("{\"text\":\"hi\"}", r.raw)
        val c = http.captured.single()
        assertEquals("api.groq.com", c.request.url.host)
        assertEquals("/openai/v1/chat/completions", c.request.url.encodedPath)
        assertEquals("Bearer gsk-test", c.request.header("Authorization"))
        val body = Json.parseToJsonElement(c.body).jsonObject
        assertEquals("openai/gpt-oss-20b", body["model"]!!.jsonPrimitive.content)
        val msgs = body["messages"]!!.jsonArray
        assertEquals("system", msgs[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("USER", msgs[1].jsonObject["content"]!!.jsonPrimitive.content)
        val rf = body["response_format"]!!.jsonObject
        assertEquals("json_schema", rf["type"]!!.jsonPrimitive.content)
        val js = rf["json_schema"]!!.jsonObject
        assertEquals("outgoing_translation", js["name"]!!.jsonPrimitive.content)
        assertEquals(false, js["strict"]!!.jsonPrimitive.boolean)
        assertEquals("object", js["schema"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test fun `null or missing content maps to EMPTY_RESPONSE`() = runTest {
        http.enqueue(200, """{"choices":[{"message":{"role":"assistant","content":null}}]}""")
        assertEquals(ProviderError.EMPTY_RESPONSE, (provider.complete(LlmRequest("s", "u", ResponseKind.INCOMING)) as ProviderResult.Failure).error)
    }

    @Test fun `429 with Retry-After maps to RATE_LIMITED`() = runTest {
        http.enqueue(429, "{}", mapOf("Retry-After" to "3"))
        val f = provider.complete(LlmRequest("s", "u", ResponseKind.INCOMING)) as ProviderResult.Failure
        assertEquals(ProviderError.RATE_LIMITED, f.error)
        assertEquals(3_000L, f.retryAfterMs)
    }

    @Test fun `listModels reads data ids from the models endpoint`() = runTest {
        http.enqueue(200, """{"object":"list","data":[{"id":"openai/gpt-oss-20b","object":"model"},{"id":"llama-x"}]}""")
        val r = provider.listModels() as ModelListResult.Ok
        assertEquals(listOf("openai/gpt-oss-20b", "llama-x"), r.ids)
        assertEquals("/openai/v1/models", http.captured.single().request.url.encodedPath)
    }

    private class RecordingSink : UsageSink {
        val calls = mutableListOf<Pair<ProviderId, TokenUsage?>>()
        override fun record(provider: ProviderId, usage: TokenUsage?) { calls += provider to usage }
    }

    private val okWithUsage = """{"choices":[{"message":{"role":"assistant","content":"{}"}}],""" +
        """"usage":{"prompt_tokens":900,"completion_tokens":150,"total_tokens":1050,"completion_tokens_details":{"reasoning_tokens":40}}}"""

    @Test fun `gpt-oss requests send reasoning_effort, low by default`() = runTest {
        http.enqueue(200, okWithUsage)
        provider.complete(LlmRequest("s", "u", ResponseKind.INCOMING))
        val body = Json.parseToJsonElement(http.captured.single().body).jsonObject
        assertEquals("low", body["reasoning_effort"]!!.jsonPrimitive.content)
    }

    @Test fun `chosen effort is sent in lower case`() = runTest {
        http.enqueue(200, okWithUsage)
        GroqProvider(http.client(), "gsk-test", "openai/gpt-oss-20b", GroqEffort.HIGH).complete(LlmRequest("s", "u", ResponseKind.INCOMING))
        assertEquals("high", Json.parseToJsonElement(http.captured.single().body).jsonObject["reasoning_effort"]!!.jsonPrimitive.content)
    }

    @Test fun `other models get no reasoning_effort, since they may reject it`() = runTest {
        http.enqueue(200, okWithUsage)
        GroqProvider(http.client(), "gsk-test", "llama-x").complete(LlmRequest("s", "u", ResponseKind.INCOMING))
        assertNull(Json.parseToJsonElement(http.captured.single().body).jsonObject["reasoning_effort"])
    }

    @Test fun `usage splits reasoning tokens out of completion tokens`() = runTest {
        val sink = RecordingSink()
        http.enqueue(200, okWithUsage)
        GroqProvider(http.client(), "gsk-test", "openai/gpt-oss-20b", usage = sink).complete(LlmRequest("s", "u", ResponseKind.INCOMING))
        assertEquals(listOf(ProviderId.GROQ to TokenUsage(input = 900, output = 110, thinking = 40)), sink.calls)
    }

    @Test fun `error responses count as a request without tokens`() = runTest {
        val sink = RecordingSink()
        http.enqueue(429, "{}")
        GroqProvider(http.client(), "gsk-test", "openai/gpt-oss-20b", usage = sink).complete(LlmRequest("s", "u", ResponseKind.INCOMING))
        assertEquals(listOf(ProviderId.GROQ to null), sink.calls)
    }

    @Test fun `missing usage object records the request with null usage`() = runTest {
        val sink = RecordingSink()
        http.enqueue(200, """{"choices":[{"message":{"role":"assistant","content":"{}"}}]}""")
        GroqProvider(http.client(), "gsk-test", "openai/gpt-oss-20b", usage = sink).complete(LlmRequest("s", "u", ResponseKind.INCOMING))
        assertEquals(listOf(ProviderId.GROQ to null), sink.calls)
    }

    @Test fun `rate-limit headers come back with the answer`() = runTest {
        http.enqueue(
            200,
            """{"choices":[{"message":{"content":"{\"text\":\"hi\"}"}}]}""",
            mapOf(
                "x-ratelimit-remaining-requests" to "980",
                "x-ratelimit-limit-requests" to "1000",
                "x-ratelimit-reset-requests" to "2m59.56s",
                "x-ratelimit-remaining-tokens" to "5000",
                "x-ratelimit-reset-tokens" to "7.66s",
            ),
        )
        val rate = (provider.complete(LlmRequest("s", "u", ResponseKind.INCOMING)) as ProviderResult.Success).rate!!
        assertEquals(980L, rate.requestsLeft)
        assertEquals(1000L, rate.requestsLimit)
        assertEquals(179_560L, rate.requestsResetMs)
        assertEquals(5000L, rate.tokensLeft)
        assertNull(rate.tokensLimit)
        assertEquals(7_660L, rate.tokensResetMs)
    }

    @Test fun `rate-limit headers also come back with a 429`() = runTest {
        http.enqueue(429, "{}", mapOf("Retry-After" to "3", "x-ratelimit-remaining-requests" to "0"))
        val f = provider.complete(LlmRequest("s", "u", ResponseKind.INCOMING)) as ProviderResult.Failure
        assertEquals(0L, f.rate!!.requestsLeft)
    }

    @Test fun `no rate-limit headers means no rate info`() = runTest {
        http.enqueue(200, """{"choices":[{"message":{"content":"{\"text\":\"hi\"}"}}]}""")
        assertNull((provider.complete(LlmRequest("s", "u", ResponseKind.INCOMING)) as ProviderResult.Success).rate)
    }
}
