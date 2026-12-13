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
import io.github.jvytrbl.dmtranslator.incoming.DmAccessibilityService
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
            body = "Accessibility → Downloaded apps → DM Translator → On. It only reads text in Instagram and TikTok.",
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
