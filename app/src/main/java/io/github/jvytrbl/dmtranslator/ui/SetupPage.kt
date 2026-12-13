package io.github.jvytrbl.dmtranslator.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.incoming.DmAccessibilityService
import io.github.jvytrbl.dmtranslator.settings.AppSettings
import io.github.jvytrbl.dmtranslator.ui.theme.Dm
import io.github.jvytrbl.dmtranslator.ui.theme.DmType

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

/** Whether the accessibility service is on, re-checked each time the app comes back. */
@Composable
fun rememberServiceEnabled(): Boolean {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(context.isServiceEnabled()) }
    LifecycleResumeEffect(Unit) {
        enabled = context.isServiceEnabled()
        onPauseOrDispose { }
    }
    return enabled
}

@Composable
fun SetupPage(s: AppSettings, nav: Nav, onBack: () -> Unit) {
    val context = LocalContext.current
    val enabled = rememberServiceEnabled()
    val hasKey = ProviderId.entries.any { s.hasKey(it) }

    BackRow("Options", onBack)
    ScreenTitle("Setup")

    Step(1, hasKey, "Add a translator key", "In Translators, open one and paste its key.")
    if (!hasKey) GlassButton("Open Translators", onClick = { nav.goTo(Tab.TRANSLATORS) }, modifier = Modifier.padding(bottom = 26.dp))

    Step(
        2,
        enabled,
        "Allow restricted settings",
        "Android blocks accessibility for sideloaded apps. Try step 3 once (you'll see “Restricted setting”). " +
            "Then open App info, tap ⋮ (top right), Allow restricted settings, and confirm.",
    )
    if (!enabled) {
        GlassButton(
            "Open App info",
            accent = false,
            onClick = { context.openSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) },
            modifier = Modifier.padding(bottom = 26.dp),
        )
    }

    Step(3, enabled, "Turn on reading", "Accessibility, Downloaded apps, DM Translator, On. It only reads text in Instagram and TikTok.")
    if (!enabled) {
        GlassButton("Open Accessibility settings", onClick = { context.openSafely(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
    }
}

@Composable
private fun Step(n: Int, done: Boolean, title: String, body: String) {
    Row(Modifier.fillMaxWidth().padding(bottom = if (done) 22.dp else 14.dp)) {
        Text(if (done) "✓" else "$n", style = DmType.Item, color = if (done) Dm.Green else Dm.Muted, modifier = Modifier.width(26.dp))
        Column {
            Text(title, style = DmType.Item, color = if (done) Dm.Muted else Dm.Text)
            if (!done) Text(body, style = DmType.Small, color = Dm.Muted, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
