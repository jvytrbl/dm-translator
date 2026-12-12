package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.translate.GroqProvider
import io.github.jvytrbl.dmtranslator.core.translate.LlmRequest
import io.github.jvytrbl.dmtranslator.core.translate.ModelListResult
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.ProviderResult
import io.github.jvytrbl.dmtranslator.core.translate.ResponseKind
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.boolean
import org.junit.Assert.assertEquals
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
}
