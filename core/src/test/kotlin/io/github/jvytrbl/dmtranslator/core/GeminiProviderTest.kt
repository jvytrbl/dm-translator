package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.translate.GeminiProvider
import io.github.jvytrbl.dmtranslator.core.translate.LlmRequest
import io.github.jvytrbl.dmtranslator.core.translate.ModelListResult
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.ProviderResult
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.ResponseKind
import io.github.jvytrbl.dmtranslator.core.translate.TokenUsage
import io.github.jvytrbl.dmtranslator.core.translate.ThinkingLevel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class GeminiProviderTest {
    private val http = FakeHttp()
    private fun provider(level: ThinkingLevel = ThinkingLevel.MINIMAL) =
        GeminiProvider(http.client(), apiKey = "test-key", model = "gemini-test", thinkingLevel = level)

    private val req = LlmRequest("SYS", "USER", ResponseKind.INCOMING)

    private fun ok(text: String) = """{"candidates":[{"content":{"role":"model","parts":[{"text":"thinking...","thought":true},{"text":${Json.encodeToString(String.serializer(), text)}}]},"finishReason":"STOP"}],"modelVersion":"x","newField":1}"""

    @Test fun `request uses the v1beta generateContent endpoint with the key in a header, not the URL`() = runTest {
        http.enqueue(200, ok("{}"))
        provider().complete(req)
        val r = http.captured.single().request
        assertEquals("POST", r.method)
        assertEquals("/v1beta/models/gemini-test:generateContent", r.url.encodedPath)
        assertEquals("generativelanguage.googleapis.com", r.url.host)
        assertEquals("test-key", r.header("x-goog-api-key"))
        assertNull(r.url.queryParameter("key"))
    }

    @Test fun `request body carries system instruction, user content, JSON mime type, schema and thinking level`() = runTest {
        http.enqueue(200, ok("{}"))
        provider().complete(req)
        val body = Json.parseToJsonElement(http.captured.single().body).jsonObject
        assertEquals("SYS", body["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
        val content = body["contents"]!!.jsonArray[0].jsonObject
        assertEquals("user", content["role"]!!.jsonPrimitive.content)
        assertEquals("USER", content["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
        val gen = body["generationConfig"]!!.jsonObject
        assertEquals("application/json", gen["responseMimeType"]!!.jsonPrimitive.content)
        assertEquals("OBJECT", gen["responseSchema"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("MINIMAL", gen["thinkingConfig"]!!.jsonObject["thinkingLevel"]!!.jsonPrimitive.content)
    }

    @Test fun `thinking level OFF omits thinkingConfig entirely`() = runTest {
        http.enqueue(200, ok("{}"))
        provider(ThinkingLevel.OFF).complete(req)
        val gen = Json.parseToJsonElement(http.captured.single().body).jsonObject["generationConfig"]!!.jsonObject
        assertFalse(gen.containsKey("thinkingConfig"))
    }

    @Test fun `answer text excludes thought parts and ignores unknown envelope fields`() = runTest {
        http.enqueue(200, ok("{\"items\":[]}"))
        val r = provider().complete(req) as ProviderResult.Success
        assertEquals("{\"items\":[]}", r.raw)
    }

    @Test fun `success toString never exposes the model output`() = runTest {
        http.enqueue(200, ok("secret words"))
        assertFalse(provider().complete(req).toString().contains("secret"))
    }

    @Test fun `prompt blocked by safety maps to BLOCKED`() = runTest {
        http.enqueue(200, """{"promptFeedback":{"blockReason":"SAFETY"}}""")
        assertEquals(ProviderError.BLOCKED, (provider().complete(req) as ProviderResult.Failure).error)
    }

    @Test fun `empty candidates map to EMPTY_RESPONSE`() = runTest {
        http.enqueue(200, """{"candidates":[]}""")
        assertEquals(ProviderError.EMPTY_RESPONSE, (provider().complete(req) as ProviderResult.Failure).error)
    }

    @Test fun `non-JSON envelope maps to MALFORMED_ENVELOPE`() = runTest {
        http.enqueue(200, "<html>oops</html>")
        assertEquals(ProviderError.MALFORMED_ENVELOPE, (provider().complete(req) as ProviderResult.Failure).error)
    }

    @Test fun `429 maps to RATE_LIMITED and reads Retry-After seconds`() = runTest {
        http.enqueue(429, "{}", mapOf("Retry-After" to "7"))
        val f = provider().complete(req) as ProviderResult.Failure
        assertEquals(ProviderError.RATE_LIMITED, f.error)
        assertEquals(7_000L, f.retryAfterMs)
    }

    @Test fun `429 without header falls back to the RetryInfo delay in the error body`() = runTest {
        http.enqueue(429, """{"error":{"code":429,"details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"12s"}]}}""")
        assertEquals(12_000L, (provider().complete(req) as ProviderResult.Failure).retryAfterMs)
    }

    @Test fun `status codes map to typed errors`() = runTest {
        mapOf(500 to ProviderError.SERVER, 503 to ProviderError.SERVER, 401 to ProviderError.AUTH, 403 to ProviderError.AUTH,
            404 to ProviderError.NOT_FOUND, 400 to ProviderError.BAD_REQUEST).forEach { (code, expected) ->
            http.enqueue(code, """{"error":{"message":"echo of user text"}}""")
            val f = provider().complete(req) as ProviderResult.Failure
            assertEquals(expected, f.error)
            assertEquals(code, f.httpStatus)
            assertFalse(f.toString().contains("echo"))
        }
    }

    @Test fun `timeouts and IO errors map to TIMEOUT and NETWORK`() = runTest {
        http.enqueueFailure(SocketTimeoutException("t"))
        assertEquals(ProviderError.TIMEOUT, (provider().complete(req) as ProviderResult.Failure).error)
        http.enqueueFailure(java.io.IOException("n"))
        assertEquals(ProviderError.NETWORK, (provider().complete(req) as ProviderResult.Failure).error)
    }

    @Test fun `invalid model id is refused before any request`() = runTest {
        val p = GeminiProvider(http.client(), "k", "../../evil?x=", ThinkingLevel.OFF)
        assertEquals(ProviderError.NOT_CONFIGURED, (p.complete(req) as ProviderResult.Failure).error)
        assertTrue(http.captured.isEmpty())
    }

    @Test fun `listModels returns ids that support generateContent, following page tokens`() = runTest {
        http.enqueue(200, """{"models":[{"name":"models/gemini-a","supportedGenerationMethods":["generateContent"]},{"name":"models/embed","supportedGenerationMethods":["embedContent"]}],"nextPageToken":"p2"}""")
        http.enqueue(200, """{"models":[{"name":"models/gemini-b","supportedGenerationMethods":["generateContent","countTokens"]}]}""")
        val r = provider().listModels() as ModelListResult.Ok
        assertEquals(listOf("gemini-a", "gemini-b"), r.ids)
        assertEquals("/v1beta/models", http.captured[0].request.url.encodedPath)
        assertEquals("p2", http.captured[1].request.url.queryParameter("pageToken"))
        assertEquals("test-key", http.captured[0].request.header("x-goog-api-key"))
    }

    @Test fun `usageMetadata is reported with thoughts kept separate`() = runTest {
        val calls = mutableListOf<Pair<ProviderId, TokenUsage?>>()
        http.enqueue(200, ok("{}").removeSuffix("}") + ""","usageMetadata":{"promptTokenCount":820,"candidatesTokenCount":95,"thoughtsTokenCount":30,"totalTokenCount":945}}""")
        GeminiProvider(http.client(), "k", "gemini-test", ThinkingLevel.MINIMAL, usage = { p, u -> calls += p to u }).complete(req)
        assertEquals(listOf(ProviderId.GEMINI to TokenUsage(input = 820, output = 95, thinking = 30)), calls)
    }

    @Test fun `thoughtsTokenCount is optional`() = runTest {
        val calls = mutableListOf<TokenUsage?>()
        http.enqueue(200, ok("{}").removeSuffix("}") + ""","usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":5,"totalTokenCount":15}}""")
        GeminiProvider(http.client(), "k", "gemini-test", ThinkingLevel.OFF, usage = { _, u -> calls += u }).complete(req)
        assertEquals(listOf<TokenUsage?>(TokenUsage(10, 5, 0)), calls)
    }

    @Test fun `negative or non-numeric counts are not trusted`() = runTest {
        val calls = mutableListOf<TokenUsage?>()
        http.enqueue(200, ok("{}").removeSuffix("}") + ""","usageMetadata":{"promptTokenCount":-5,"candidatesTokenCount":"x"}}""")
        GeminiProvider(http.client(), "k", "gemini-test", ThinkingLevel.OFF, usage = { _, u -> calls += u }).complete(req)
        assertEquals(listOf<TokenUsage?>(null), calls)
    }
}
