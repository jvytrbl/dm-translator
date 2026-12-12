package io.github.jvytrbl.dmtranslator.log

import android.util.Log
import io.github.jvytrbl.dmtranslator.BuildConfig
import io.github.jvytrbl.dmtranslator.core.log.DiagnosticsLog
import io.github.jvytrbl.dmtranslator.core.log.LogEvent
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId

/** Debug builds only. Receives ids, enum reasons and status codes; there is no way to pass text. */
object AndroidDiagnosticsLog : DiagnosticsLog {
    private const val TAG = "DMT"

    override fun log(event: LogEvent, provider: ProviderId?, ids: List<String>, reason: Enum<*>?, httpStatus: Int?) {
        if (!BuildConfig.DEBUG) return
        Log.d(TAG, "$event provider=$provider ids=$ids reason=$reason status=$httpStatus")
    }
}
