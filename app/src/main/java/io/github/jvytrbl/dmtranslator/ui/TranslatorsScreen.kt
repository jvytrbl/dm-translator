package io.github.jvytrbl.dmtranslator.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jvytrbl.dmtranslator.core.translate.ConnectionReport
import io.github.jvytrbl.dmtranslator.core.translate.GroqEffort
import io.github.jvytrbl.dmtranslator.core.translate.ModelCheck
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.ThinkingLevel
import io.github.jvytrbl.dmtranslator.core.translate.TranslationCheck
import io.github.jvytrbl.dmtranslator.core.usage.ProviderQuota
import io.github.jvytrbl.dmtranslator.settings.AppSettings
import io.github.jvytrbl.dmtranslator.ui.theme.Dm
import io.github.jvytrbl.dmtranslator.ui.theme.DmType

@Composable
fun TranslatorsScreen(s: AppSettings, vm: SettingsViewModel, nav: Nav) {
    val quota by vm.quota.collectAsStateWithLifecycle()
    val test by vm.test.collectAsStateWithLifecycle()
    val now = tickingNow()

    Brand()
    ScreenTitle("Translators")
    MainPicker(s, quota, now, onPick = vm::setPrimary)
    Hint("If the main one can't answer, the next in line takes over.", Modifier.padding(start = 2.dp, top = 12.dp, bottom = 28.dp))

    GroupLabel("In line")
    val line = s.inLine().filter { s.ready(it) || it == s.primary }
    line.forEachIndexed { i, id ->
        QueueRow(
            mark = "${i + 1}",
            id = id,
            detail = if (s.ready(id)) statusLine(id, quota[id], now) else "Needs a model. Open to pick one.",
            detailColor = detailColor(quota[id], now, s.ready(id)),
            end = if (id == s.primary) "Main" else null,
            onClick = { nav.openProvider(id) },
        )
    }
    ProviderId.entries.filter { it !in line && s.hasKey(it) }.forEach { id ->
        QueueRow("!", id, "Needs a model. Open to pick one.", Dm.Amber, null) { nav.openProvider(id) }
    }
    ProviderId.entries.filterNot { s.hasKey(it) }.forEach { id ->
        QueueRow("+", id, "Not connected. Tap to add a key.", Dm.Muted, null, connected = false) { nav.openProvider(id) }
    }

    GlassButton(
        if (test == TestState.Running) "Checking…" else "Check all connections",
        onClick = vm::testConnection,
        enabled = test != TestState.Running,
        modifier = Modifier.padding(top = 20.dp),
    )
    TestResults(test, only = null, useModel = { id, m -> vm.saveModel(id, m) })
}

private fun detailColor(q: ProviderQuota?, now: Long, ready: Boolean): Color = when {
    !ready -> Dm.Amber
    q?.coolingDown(now) == true -> Dm.Red
    q != null && q.level(now) == io.github.jvytrbl.dmtranslator.core.usage.QuotaLevel.LOW -> Dm.Amber
    else -> Dm.Muted
}

@Composable
private fun QueueRow(
    mark: String,
    id: ProviderId,
    detail: String,
    detailColor: Color,
    end: String?,
    connected: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().alpha(if (connected) 1f else 0.6f).clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(mark, style = DmType.Small, color = Dm.Muted, modifier = Modifier.width(22.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProviderDot(id, connected)
                Spacer(Modifier.width(8.dp))
                Text(id.label(), style = DmType.Item, color = Dm.Text)
            }
            Text(detail, style = DmType.Small, color = detailColor, modifier = Modifier.padding(top = 3.dp))
        }
        if (end != null) Text(end, style = DmType.Tiny, color = Dm.Muted)
    }
}

/** The main translator, on glass. Tapping opens a frosted menu of every translator. */
@Composable
private fun MainPicker(s: AppSettings, quota: Map<ProviderId, ProviderQuota>, now: Long, onPick: (ProviderId) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val gap = with(density) { 8.dp.roundToPx() }
    Box {
        Glass(
            Modifier.fillMaxWidth().onSizeChanged { size = it }
                .clickable(role = Role.DropdownList, onClickLabel = "Choose main translator") { open = true },
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Main translator", style = DmType.Tiny, color = Dm.Muted)
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        ProviderDot(s.primary)
                        Spacer(Modifier.width(9.dp))
                        Text(s.primary.label(), style = DmType.Item.copy(fontSize = DmType.Item.fontSize * 1.12f), color = Dm.Text)
                    }
                }
                Icon(DmIcons.ChevronDown, null, tint = Dm.Muted, modifier = Modifier.size(18.dp))
            }
        }
        if (open) {
            Popup(
                offset = IntOffset(0, size.height + gap),
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                Glass(Modifier.width(with(density) { size.width.toDp() }), shape = Dm.ShapeBar, tint = Dm.GlassMenu, frosted = true) {
                    Column(Modifier.padding(6.dp)) {
                        ProviderId.entries.forEach { id ->
                            val enabled = id == ProviderId.GEMINI || s.ready(id)
                            val selected = id == s.primary
                            val detail = when {
                                !s.hasKey(id) -> "Add a key first"
                                !s.ready(id) -> "Needs a model first"
                                else -> statusLine(id, quota[id], now)
                            }
                            Row(
                                Modifier.fillMaxWidth().clip(Dm.ShapeTab)
                                    .let { if (selected) it.background(Dm.Accent.copy(alpha = 0.16f)).border(0.75.dp, MenuRim, Dm.ShapeTab) else it }
                                    .selectable(selected, enabled = enabled, role = Role.RadioButton) { onPick(id); open = false }
                                    .alpha(if (enabled) 1f else 0.45f)
                                    .padding(horizontal = 12.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ProviderDot(id, connected = s.hasKey(id))
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(id.label(), style = DmType.Item, color = Dm.Text)
                                    Text(detail, style = DmType.Tiny, color = Dm.Muted)
                                }
                                if (selected) Icon(DmIcons.Check, null, tint = Dm.Accent, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

private val MenuRim = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.08f)))

// ---------- One translator: key, model, thinking ----------

@Composable
fun ProviderPage(id: ProviderId, s: AppSettings, vm: SettingsViewModel, onBack: () -> Unit) {
    val quota by vm.quota.collectAsStateWithLifecycle()
    val test by vm.test.collectAsStateWithLifecycle()
    val now = tickingNow()

    BackRow("Translators", onBack)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
        ProviderDot(id, connected = s.hasKey(id), size = 12.dp)
        Spacer(Modifier.width(12.dp))
        Text(id.label(), style = DmType.Title, color = Dm.Text)
    }
    Hint(
        when {
            !s.hasKey(id) -> "Not connected yet."
            !s.ready(id) -> "Key saved. Pick a model below."
            else -> statusLine(id, quota[id], now) + if (id == s.primary) " · main" else ""
        },
        Modifier.padding(bottom = 28.dp),
        style = DmType.Body,
    )

    // Key
    GroupLabel("Key")
    val input = rememberTextFieldState()
    Hint(if (s.hasKey(id)) "Saved and encrypted on this phone." else "Paste your key to connect.", Modifier.padding(bottom = 10.dp))
    id.keyNote()?.let { Hint(it, Modifier.padding(bottom = 10.dp)) }
    OutlinedSecureTextField(
        state = input,
        label = { Text(if (s.hasKey(id)) "Replace key" else "Paste key") },
        shape = Dm.Shape,
        colors = fieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        GlassButton(
            "Save key",
            onClick = { vm.saveKey(id, input.text.toString()); input.clearText() },
            enabled = input.text.isNotBlank(),
            modifier = Modifier.weight(1f).padding(top = 8.dp),
        )
        if (s.hasKey(id)) QuietButton("Remove", onClick = { vm.clearKey(id) }, color = Dm.Red)
    }

    // Model
    if (s.hasKey(id) || id == ProviderId.GEMINI || id == ProviderId.GROQ) {
        Spacer(Modifier.height(32.dp))
        GroupLabel("Model")
        val current = s.modelFor(id)
        var value by remember(current) { mutableStateOf(current) }
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            placeholder = { Text("Pick one with Check connection") },
            singleLine = true,
            shape = Dm.Shape,
            colors = fieldColors(),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Hint(
                if (id == ProviderId.OPENROUTER) "Only free models are listed." else "Check connection lists the models you can use.",
                Modifier.weight(1f),
            )
            if (value != current) QuietButton("Save model", onClick = { vm.saveModel(id, value) }, color = Dm.Accent)
        }
    }

    // Thinking
    when (id) {
        ProviderId.GEMINI -> {
            Spacer(Modifier.height(28.dp))
            GroupLabel("Thinking")
            Segmented(ThinkingLevel.entries, s.thinkingLevel, { it.name.lowercase().replaceFirstChar(Char::uppercase) }, vm::setThinking)
            Hint("Minimal is fastest and uses the least. Off sends no thinking setting, for models that reject it.", Modifier.padding(top = 10.dp))
        }
        ProviderId.GROQ -> {
            Spacer(Modifier.height(28.dp))
            GroupLabel("Thinking")
            Segmented(GroqEffort.entries, s.groqEffort, { it.name.lowercase().replaceFirstChar(Char::uppercase) }, vm::setGroqEffort)
            Hint("For gpt-oss models. Low is fastest; raise it if slang comes out wrong.", Modifier.padding(top = 10.dp))
        }
        else -> Unit
    }

    if (s.hasKey(id)) {
        GlassButton(
            if (test == TestState.Running) "Checking…" else "Check connection",
            onClick = vm::testConnection,
            enabled = test != TestState.Running,
            modifier = Modifier.padding(top = 28.dp),
        )
        TestResults(test, only = id, useModel = { p, m -> vm.saveModel(p, m) })
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Dm.Accent,
    unfocusedBorderColor = Dm.Line,
    focusedLabelColor = Dm.Accent,
    unfocusedLabelColor = Dm.Muted,
    cursorColor = Dm.Accent,
    focusedTextColor = Dm.Text,
    unfocusedTextColor = Dm.Text,
    unfocusedPlaceholderColor = Dm.Muted,
    focusedPlaceholderColor = Dm.Muted,
    focusedContainerColor = Dm.Glass,
    unfocusedContainerColor = Dm.Glass,
)

/** Where to get a key and what its free tier means. */
private fun ProviderId.keyNote(): String? = when (this) {
    ProviderId.GEMINI -> "Free key at aistudio.google.com."
    ProviderId.GROQ -> "Free key at console.groq.com."
    ProviderId.MISTRAL -> "Free Experiment plan at console.mistral.ai. Mistral may use what you send to improve its models. Saba is built for Arabic."
    ProviderId.OPENROUTER -> "Key at openrouter.ai. Free models have daily limits, and some may keep prompts for training."
}

// ---------- Check connection results ----------

@Composable
private fun TestResults(test: TestState, only: ProviderId?, useModel: (ProviderId, String) -> Unit) {
    when (test) {
        TestState.Idle -> Hint(
            "Checks each saved key: the model must exist and one sample message must translate. 1 request each.",
            Modifier.padding(top = 10.dp),
        )
        TestState.Running -> Box(Modifier.fillMaxWidth().padding(top = 16.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(22.dp), color = Dm.Accent, strokeWidth = 2.dp)
        }
        TestState.NoKey -> Hint("Save a key first.", Modifier.padding(top = 10.dp))
        is TestState.Done -> Column(Modifier.padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            test.unreadableKeys.filter { only == null || it == only }.forEach {
                ResultLine(false, "${it.label()}: this key can't be read on this phone. Remove it and paste it again.")
            }
            test.reports.filter { only == null || it.provider == only }.forEach { r -> Report(r, showName = only == null) { useModel(r.provider, it) } }
        }
    }
}

@Composable
private fun Report(r: ConnectionReport, showName: Boolean, useModel: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showName) Row(verticalAlignment = Alignment.CenterVertically) {
            ProviderDot(r.provider)
            Spacer(Modifier.width(9.dp))
            Text(r.provider.label(), style = DmType.Name, color = Dm.Text)
        }
        when (val m = r.model) {
            ModelCheck.Found -> ResultLine(true, "Model found")
            is ModelCheck.NotFound -> {
                ResultLine(false, if (m.suggestions.isEmpty()) "Model not found, and none listed." else "Model not found. Tap one to use it:")
                m.suggestions.forEach { id ->
                    Text(
                        id,
                        style = DmType.Small,
                        color = Dm.Accent,
                        modifier = Modifier.fillMaxWidth().clip(Dm.ShapeInner).clickable { useModel(id) }.padding(start = 22.dp, top = 6.dp, bottom = 6.dp),
                    )
                }
            }
            is ModelCheck.ListFailed -> ResultLine(false, "Couldn't list models: " + m.error.describe())
        }
        when (val t = r.translation) {
            TranslationCheck.NotRun -> Unit
            is TranslationCheck.Ok -> ResultLine(true, "Sample translated: \"${t.result.translation}\"")
            is TranslationCheck.Failed -> ResultLine(false, "Sample failed: " + t.reason.describe())
        }
    }
}

@Composable
private fun ResultLine(ok: Boolean, text: String) {
    Row {
        Text(if (ok) "✓" else "✗", style = DmType.Small, color = if (ok) Dm.Green else Dm.Red, modifier = Modifier.width(22.dp))
        Text(text, style = DmType.Small, color = Dm.Text)
    }
}
