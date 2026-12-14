package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.config.RequestConfig
import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import io.github.jvytrbl.dmtranslator.core.translate.ConnectionTester
import io.github.jvytrbl.dmtranslator.core.translate.FailureReason
import io.github.jvytrbl.dmtranslator.core.translate.ModelCheck
import io.github.jvytrbl.dmtranslator.core.translate.ModelInfo
import io.github.jvytrbl.dmtranslator.core.translate.ModelListResult
import io.github.jvytrbl.dmtranslator.core.translate.ModelPrice
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.RequestGate
import io.github.jvytrbl.dmtranslator.core.translate.TranslationCheck
import io.github.jvytrbl.dmtranslator.core.validate.ValidationFailure
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class ConnectionTesterTest {
    private fun tester(scope: kotlinx.coroutines.test.TestScope) =
        ConnectionTester(ValidationConfig(), RequestConfig(), RequestGate(0, { scope.testScheduler.currentTime }) { delay(it) })

    private val good = """{"items":[{"id":"m1","source_lang":"ar","translation":"It's gross here","slang_notes":[],"tone":"annoyed","ambiguous":false,"alternative":null}]}"""

    @Test fun `model present and translation validates gives a full pass`() = runTest {
        val p = FakeProvider(ProviderId.GEMINI).succeed(good)
        p.models = ModelListResult.Ok(listOf("gemini-3.5-flash", "gemini-x"))
        val r = tester(this).test(p, "gemini-3.5-flash")
        assertEquals(ModelCheck.Found, r.model)
        assertEquals("It's gross here", (r.translation as TranslationCheck.Ok).result.translation)
    }

    @Test fun `missing model id is reported with suggestions and no translation call is made`() = runTest {
        val p = FakeProvider(ProviderId.GEMINI)
        p.models = ModelListResult.Ok(listOf("gemini-3.6-flash", "gemini-pro", "embedding-001"))
        val r = tester(this).test(p, "gemini-9-flash")
        assertEquals(listOf("gemini-3.6-flash"), (r.model as ModelCheck.NotFound).suggestions)
        assertEquals(TranslationCheck.NotRun, r.translation)
        assertTrue(p.requests.isEmpty())
    }

    @Test fun `an OpenRouter routing shortcut still finds the listed model, and the full list comes back with prices`() = runTest {
        val p = FakeProvider(ProviderId.OPENROUTER).succeed(good)
        val paid = ModelInfo("g/flash-lite", ModelPrice(BigDecimal("0.25"), BigDecimal("1.5")), thinking = true)
        val free = ModelInfo("m/x:free", ModelPrice(BigDecimal.ZERO, BigDecimal.ZERO))
        p.models = ModelListResult.Ok(listOf("g/flash-lite", "m/x:free"), mapOf(paid.id to paid, free.id to free))
        val r = tester(this).test(p, "g/flash-lite:nitro")
        assertEquals(ModelCheck.Found, r.model)
        assertTrue(r.translation is TranslationCheck.Ok)
        assertEquals(listOf(paid, free), r.models)
    }

    @Test fun `OpenRouter suggests only free models when the id is missing, but still returns every model`() = runTest {
        val p = FakeProvider(ProviderId.OPENROUTER)
        val ids = listOf("z/paid", "m/x:free", "a/y:free")
        p.models = ModelListResult.Ok(ids, ids.associateWith { ModelInfo(it) })
        val r = tester(this).test(p, "gone/model")
        assertEquals(listOf("a/y:free", "m/x:free"), (r.model as ModelCheck.NotFound).suggestions)
        assertEquals(3, r.models.size)
        assertTrue(p.requests.isEmpty())
    }

    @Test fun `Check connection always really asks, and a pass clears a remembered failure`() = runTest {
        val gate = RequestGate(0, { testScheduler.currentTime }) { delay(it) }
        gate.markBroken(ProviderId.GEMINI, "", ProviderError.NOT_FOUND, 120_000)
        val p = FakeProvider(ProviderId.GEMINI).succeed(good)
        p.models = ModelListResult.Ok(listOf("gemini-3.5-flash"))
        val r = ConnectionTester(ValidationConfig(), RequestConfig(), gate).test(p, "gemini-3.5-flash")
        assertTrue(r.translation is TranslationCheck.Ok)
        assertEquals(1, p.requests.size)
        assertEquals(null, gate.brokenError(ProviderId.GEMINI, ""))
    }

    @Test fun `bad key is reported from the model list`() = runTest {
        val p = FakeProvider(ProviderId.GROQ)
        p.models = ModelListResult.Failed(ProviderError.AUTH, 401)
        val r = tester(this).test(p, "openai/gpt-oss-20b")
        assertEquals(ModelCheck.ListFailed(ProviderError.AUTH), r.model)
        assertEquals(TranslationCheck.NotRun, r.translation)
    }

    @Test fun `output that fails validation is reported, never shown`() = runTest {
        val bad = good.replace("It's gross here", "خايس هنا")
        val p = FakeProvider(ProviderId.GEMINI).succeed(bad).succeed(bad)
        p.models = ModelListResult.Ok(listOf("m"))
        val r = tester(this).test(p, "m")
        assertEquals(TranslationCheck.Failed(FailureReason.Validation(ValidationFailure.WRONG_SCRIPT)), r.translation)
    }
}
