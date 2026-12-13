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
    Section("Instagram readability probe (v0.1.6)") {
        Text(
            "Tap Reset, open an Instagram chat with Arabic or Chinese messages for about 10 seconds, " +
                "press Home, wait 5 seconds, then come back here. Only counts are shown; no message text is stored.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row { OutlinedButton(onClick = ProbeState::reset) { Text("Reset counters") } }
        Text("Service connected: " + if (p.connected) "yes" else "no")
        Text("Screen checks done: ${p.scans}  (via active window ${p.viaActiveRoot}, via window list ${p.viaWindowList}, Instagram screen not found ${p.skippedNoRoot})")
        p.best?.let { SummaryView("Best check (the one with the most Arabic/Chinese)", it) }
        p.last?.let { SummaryView("Latest check", it) }

        Text("Is Instagram on screen? (one entry per second, newest last)", style = MaterialTheme.typography.labelLarge)
        Text(
            if (p.foregroundTimeline.isEmpty()) "no entries yet" else p.foregroundTimeline.joinToString(" "),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "A, B, C are three different ways of asking \"is Instagram on screen?\". A letter means that way said yes; \"-\" means no. " +
                "While you're in Instagram we want letters; after you press Home we want \"---\".",
            style = MaterialTheme.typography.bodySmall,
        )
        if (p.windows.isNotEmpty()) {
            Text("Windows at the last check:", style = MaterialTheme.typography.labelLarge)
            p.windows.forEach { Text("  $it", style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun SummaryView(label: String, s: ProbeSummary) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text("Screen items looked at: ${s.nodesVisited}${if (s.truncated) " (limit hit)" else ""}")
        Text("Pieces of text found: ${s.textStrings}")
        Text("Text containing Arabic/Chinese characters (raw): ${s.rawWithScript}")
        Text("Accepted for translation: Arabic ${s.arabic} · Chinese ${s.chinese}")
        Text("Message box skipped: ${s.editableSkipped}")
        if (s.topViewIds.isNotEmpty()) {
            Text("Where Arabic/Chinese text was found:", style = MaterialTheme.typography.bodySmall)
            s.topViewIds.forEach { (id, n) -> Text("  ${id.substringAfter(":id/")} × $n", style = MaterialTheme.typography.bodySmall) }
        }
    }
}
