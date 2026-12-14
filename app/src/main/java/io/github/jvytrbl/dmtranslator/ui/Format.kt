package io.github.jvytrbl.dmtranslator.ui

import io.github.jvytrbl.dmtranslator.core.translate.FailureReason
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 950 → "950", 1234 → "1.2k", 31200 → "31.2k", 1200000 → "1.2M". */
internal fun compact(n: Long): String = when {
    n < 1_000 -> n.toString()
    n < 1_000_000 -> String.format(Locale.US, "%.1fk", n / 1_000.0).replace(".0k", "k")
    else -> String.format(Locale.US, "%.1fM", n / 1_000_000.0).replace(".0M", "M")
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

/** Wall-clock milliseconds as "08:00" in the phone's time zone. */
internal fun clock(ms: Long): String = TIME.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

/** 1000 → "1,000". */
internal fun num(n: Long): String = NumberFormat.getIntegerInstance(Locale.US).format(n)

internal fun ProviderError.describe(): String = when (this) {
    ProviderError.AUTH -> "key rejected (401/403)"
    ProviderError.RATE_LIMITED -> "too many requests (429), try later"
    ProviderError.NOT_FOUND -> "not available to your account with these settings (404). Try Thinking: Auto, turn off Fastest server, or pick another model"
    ProviderError.NO_CREDIT -> "out of credit (402): top up at openrouter.ai, or pick a free model"
    ProviderError.BAD_REQUEST -> "request rejected (400). If thinking is set, try Off"
    ProviderError.SERVER -> "provider error (5xx)"
    ProviderError.NETWORK -> "network error"
    ProviderError.TIMEOUT -> "timed out"
    ProviderError.EMPTY_RESPONSE -> "empty response"
    ProviderError.BLOCKED -> "blocked by the provider's safety filter"
    ProviderError.MALFORMED_ENVELOPE -> "unexpected response format"
    ProviderError.NOT_CONFIGURED -> "key or model ID missing"
    ProviderError.UNEXPECTED -> "unexpected error in the app"
    ProviderError.BUDGET_REACHED -> "today's token budget is used up"
}

internal fun FailureReason.describe(): String = when (this) {
    is FailureReason.Provider -> error.describe()
    is FailureReason.Validation -> "answer failed the safety check (${failure.name.lowercase().replace('_', ' ')})"
}
