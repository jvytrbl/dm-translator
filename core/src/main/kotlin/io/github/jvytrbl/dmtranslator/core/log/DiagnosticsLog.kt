package io.github.jvytrbl.dmtranslator.core.log

import io.github.jvytrbl.dmtranslator.core.translate.ProviderId

enum class LogEvent {
    REQUEST, REQUEST_FAILED, RETRY, RATE_LIMIT_BLOCK, FALLBACK,
    VALIDATION_FAILED, CORRECTIVE_RETRY, GAVE_UP, BATCH_CAPPED, RACE_WON,
}

/**
 * Diagnostics sink. The signature has no free-text parameter on purpose: only generated ids,
 * enum reasons and HTTP status codes can be logged, so message text cannot leak through it.
 */
interface DiagnosticsLog {
    fun log(
        event: LogEvent,
        provider: ProviderId? = null,
        ids: List<String> = emptyList(),
        reason: Enum<*>? = null,
        httpStatus: Int? = null,
    )

    companion object {
        val NONE: DiagnosticsLog = object : DiagnosticsLog {
            override fun log(event: LogEvent, provider: ProviderId?, ids: List<String>, reason: Enum<*>?, httpStatus: Int?) = Unit
        }
    }
}
