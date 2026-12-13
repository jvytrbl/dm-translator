package io.github.jvytrbl.dmtranslator.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jvytrbl.dmtranslator.core.incoming.ProbeSummary
import io.github.jvytrbl.dmtranslator.incoming.DmAccessibilityService
import io.github.jvytrbl.dmtranslator.incoming.ProbeState
import io.github.jvytrbl.dmtranslator.settings.AppSettings

private fun Context.isServiceEnabled(): Boolean {
    val am = getSystemService(AccessibilityManager::class.java) ?: return false
    return am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
        val si = it.resolveInfo.serviceInfo
        si.packageName == packageName && si.name == DmAccessibilityService::class.java.name
    }
}

private fun Context.openSafely(intent: Intent) {
    try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
fun SetupSection(s: AppSettings) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(context.isServiceEnabled()) }
    LifecycleResumeEffect(Unit) {
        enabled = context.isServiceEnabled()
        onPauseOrDispose { }
    }

    Section("Setup") {
        Step(done = s.hasGeminiKey, n = 1, title = "Enter your Gemini API key", body = "Below, in the Gemini API key card.")
        Step(
            done = enabled,
            n = 2,
            title = "Allow restricted settings",
            body = "Android 13+ blocks accessibility for sideloaded apps. First try step 3 once (you'll see \"Restricted setting\"). " +
                "Then open App info, tap ⋮ (top right) → Allow restricted settings, and confirm.",
        )
        if (!enabled) {
            OutlinedButton(onClick = {
                context.openSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }) { Text("Open App info") }
        }
        Step(
            done = enabled,
            n = 3,
            title = "Turn on the accessibility service",
            body = "Accessibility → Downloaded apps → DM Translator → On. It only reads text in Instagram.",
        )
        if (!enabled) {
            Button(onClick = { context.openSafely(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Open Accessibility settings") }
        }
    }
}

@Composable
private fun Step(done: Boolean, n: Int, title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text((if (done) "✓ " else "$n. ") + title, style = MaterialTheme.typography.labelLarge)
        if (!done) Text(body, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun ProbeSection() {
    val p by ProbeState.state.collectAsStateWithLifecycle()
    Section("Instagram readability probe") {
        Text(
            "Open an Instagram DM thread that has Arabic or Chinese messages, scroll a little, then come back here. " +
                "Only counts are shown; no message text is stored.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Service connected: " + if (p.connected) "yes" else "no")
        Text("Scans of Instagram: ${p.scans}")
        p.best?.let { SummaryView("Best scan", it) }
        p.last?.let { SummaryView("Last scan", it) }
        Text("Foreground check (window list): Instagram active = ${if (p.instagramForeground) "yes" else "no"}, windows seen = ${p.lastWindowCount}")
        Text("Times leaving Instagram was detected: ${p.leaveDetections}")
        Row { OutlinedButton(onClick = ProbeState::reset) { Text("Reset counters") } }
    }
}

@Composable
private fun SummaryView(label: String, s: ProbeSummary) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text("Nodes visited: ${s.nodesVisited}${if (s.truncated) " (limit hit)" else ""}")
        Text("Text strings read: ${s.textStrings}")
        Text("Arabic strings: ${s.arabic} · Chinese strings: ${s.chinese}")
        Text("Editable (composer) skipped: ${s.editableSkipped}")
        if (s.topViewIds.isNotEmpty()) {
            Text("Where Arabic/Chinese text was found:", style = MaterialTheme.typography.bodySmall)
            s.topViewIds.forEach { (id, n) -> Text("  ${id.substringAfter(":id/")} × $n", style = MaterialTheme.typography.bodySmall) }
        }
    }
}
