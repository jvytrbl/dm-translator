package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.config.RequestConfig
import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import io.github.jvytrbl.dmtranslator.core.translate.ConnectionTester
import io.github.jvytrbl.dmtranslator.core.translate.FailureReason
import io.github.jvytrbl.dmtranslator.core.translate.ModelCheck
import io.github.jvytrbl.dmtranslator.core.translate.ModelListResult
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
