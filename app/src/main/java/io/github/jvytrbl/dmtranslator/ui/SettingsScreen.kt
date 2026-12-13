package io.github.jvytrbl.dmtranslator.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jvytrbl.dmtranslator.core.translate.ConnectionReport
import io.github.jvytrbl.dmtranslator.core.translate.FailureReason
import io.github.jvytrbl.dmtranslator.core.translate.GroqEffort
import io.github.jvytrbl.dmtranslator.core.translate.ModelCheck
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.ThinkingLevel
import io.github.jvytrbl.dmtranslator.core.translate.TranslationCheck
import io.github.jvytrbl.dmtranslator.settings.AppSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: SettingsViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val test by vm.test.collectAsStateWithLifecycle()
    val usage by vm.usage.collectAsStateWithLifecycle()
    val budget by vm.budget.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val quota by vm.quota.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) { vm.refreshQuota() }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("DM Translator") }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val s = settings ?: return@Scaffold
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            RateLimitCard(quota, ProviderId.entries.filter { s.hasKey(it) })
            UsageCard(usage, budget, s.dailyTokenLimit, vm)
            SetupSection(s)
            KeyCard(ProviderId.GEMINI, s.hasGeminiKey, required = true, vm)
            KeyCard(ProviderId.GROQ, s.hasGroqKey, required = false, vm)
            KeyCard(ProviderId.MISTRAL, s.hasMistralKey, required = false, vm)
            KeyCard(ProviderId.OPENROUTER, s.hasOpenrouterKey, required = false, vm)
            ProviderCard(s, vm)
            ModelCard(s, vm)
            BehaviourCard(s, vm)
            TestCard(test, vm)
            PrivacyNotice()
        }
    }
}

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun KeyCard(id: ProviderId, saved: Boolean, required: Boolean, vm: SettingsViewModel) {
    val input = rememberTextFieldState()
    Section("${id.label()} API key" + if (required) "" else " (optional)") {
        Text(if (saved) "Saved and encrypted on this device." else "Not set.", style = MaterialTheme.typography.bodySmall)
        id.keyNote()?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        OutlinedSecureTextField(
            state = input,
            label = { Text(if (saved) "Replace key" else "Paste key") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    vm.saveKey(id, input.text.toString())
                    input.clearText()
                },
                enabled = input.text.isNotBlank(),
            ) { Text("Save") }
            if (saved) OutlinedButton(onClick = { vm.clearKey(id) }) { Text("Remove") }
        }
    }
}

@Composable
private fun ProviderCard(s: AppSettings, vm: SettingsViewModel) {
    Section("Primary provider") {
        ProviderId.entries.forEach { id ->
            val enabled = id == ProviderId.GEMINI || s.ready(id)
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(selected = s.primary == id, enabled = enabled, role = Role.RadioButton) { vm.setPrimary(id) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = s.primary == id, onClick = null, enabled = enabled)
                Spacer(Modifier.size(8.dp))
                Text(id.label())
            }
        }
        Text(
            "A provider can be chosen once it has a key and a model. The first other ready provider " +
                "(in this order) is the backup, used when the primary returns 429 (rate limited) or a 5xx error.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun ModelCard(s: AppSettings, vm: SettingsViewModel) {
    Section("Model IDs") {
        ModelField(ProviderId.GEMINI, s.geminiModel, vm)
        ModelField(ProviderId.GROQ, s.groqModel, vm)
        if (s.hasMistralKey) ModelField(ProviderId.MISTRAL, s.mistralModel, vm)
        if (s.hasOpenrouterKey) ModelField(ProviderId.OPENROUTER, s.openrouterModel, vm)
        Text(
            "Use Test connection to check an ID against the provider's live model list, then tap a suggested ID to use it. " +
                "Mistral and OpenRouter start with no model: run Test connection and pick one (OpenRouter lists only free models).",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun ModelField(id: ProviderId, current: String, vm: SettingsViewModel) {
    var value by remember(current) { mutableStateOf(current) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            label = { Text(id.label()) },
            placeholder = { Text("Pick one via Test connection") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { vm.saveModel(id, value) }, enabled = value != current) { Text("Save") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BehaviourCard(s: AppSettings, vm: SettingsViewModel) {
    Section("Behaviour") {
        Text("Gemini thinking level", style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val levels = ThinkingLevel.entries
            levels.forEachIndexed { i, level ->
                SegmentedButton(
                    selected = s.thinkingLevel == level,
                    onClick = { vm.setThinking(level) },
                    shape = SegmentedButtonDefaults.itemShape(i, levels.size),
                ) { Text(level.name.lowercase().replaceFirstChar { it.uppercase() }, maxLines = 1) }
            }
        }
        Text(
            "Minimal is fastest and uses the least quota. Off sends no thinking setting (needed for models that reject it).",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(4.dp))
        Text("Groq thinking level", style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val efforts = GroqEffort.entries
            efforts.forEachIndexed { i, effort ->
                SegmentedButton(
                    selected = s.groqEffort == effort,
                    onClick = { vm.setGroqEffort(effort) },
                    shape = SegmentedButtonDefaults.itemShape(i, efforts.size),
                ) { Text(effort.name.lowercase().replaceFirstChar { it.uppercase() }, maxLines = 1) }
            }
        }
        Text(
            "How long Groq's gpt-oss model thinks before answering. Low is fastest and uses the fewest tokens; " +
                "raise it if tricky slang comes out wrong. Other Groq models ignore this.",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Detect Arabizi", style = MaterialTheme.typography.labelLarge)
                Text("Also translate Arabic written in Latin letters (e.g. 3ndi, 7abibi). May catch some English.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = s.arabiziEnabled, onCheckedChange = vm::setArabizi)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Check my replies", style = MaterialTheme.typography.labelLarge)
                Text("After translating your reply, translate it back to English so you can see what it says. Uses one extra request.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = s.backTranslationEnabled, onCheckedChange = vm::setBackTranslation)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Second opinion on unclear messages", style = MaterialTheme.typography.labelLarge)
                Text(
                    "When a message is marked \"?\", also ask the other provider and show both answers side by side. " +
                        "Needs both keys and uses one extra request per unclear message, so your free quota runs out faster.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = s.compareEnabled, onCheckedChange = vm::setCompare)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Show pronunciation", style = MaterialTheme.typography.labelLarge)
                Text(
                    "Learning mode: under each message, how to say it in simple letters (e.g. \"wǒ chī fàn\", \"as7a bil3ada\"). " +
                        "Turn off to save some tokens.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = s.pronunciation, onCheckedChange = vm::setPronunciation)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Quick mode", style = MaterialTheme.typography.labelLarge)
                Text(
                    "Friends' messages are translated without slang notes, which is faster. Tap \"more\" on the bar to get the notes for one message.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = s.quickMode, onCheckedChange = vm::setQuickMode)
        }
    }
}

@Composable
private fun TestCard(test: TestState, vm: SettingsViewModel) {
    Section("Test connection") {
        Button(onClick = vm::testConnection, enabled = test != TestState.Running) { Text("Test connection") }
        when (test) {
            TestState.Idle -> Text("Checks each saved key: the model ID must exist, and one sample message must translate and pass validation. Uses 1 request per provider.", style = MaterialTheme.typography.bodySmall)
            TestState.Running -> CircularProgressIndicator(Modifier.size(24.dp))
            TestState.NoKey -> Text("Save an API key first.")
            is TestState.Done -> {
                test.unreadableKeys.forEach {
                    Text("✗ ${it.label()}: the saved key can't be decrypted on this device. Remove it and paste it again.")
                }
                test.reports.forEach { r -> ReportView(r) { vm.saveModel(r.provider, it) } }
            }
        }
    }
}

@Composable
private fun ReportView(r: ConnectionReport, useModel: (String) -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(r.provider.label(), style = MaterialTheme.typography.titleSmall)
            when (val m = r.model) {
                ModelCheck.Found -> Text("✓ Model ID found")
                is ModelCheck.NotFound -> {
                    Text(if (m.suggestions.isEmpty()) "✗ Model ID not found, and none listed." else "✗ Model ID not found. Tap one to use it:")
                    m.suggestions.forEach { id ->
                        TextButton(onClick = { useModel(id) }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(id) }
                    }
                }
                is ModelCheck.ListFailed -> Text("✗ Couldn't list models: " + m.error.describe())
            }
            when (val t = r.translation) {
                TranslationCheck.NotRun -> Unit
                is TranslationCheck.Ok -> Text("✓ Sample translated and validated: \"${t.result.translation}\"")
                is TranslationCheck.Failed -> Text("✗ Sample failed: " + t.reason.describe())
            }
        }
    }
}

@Composable
/** Where to get a key and what its free tier means. */
private fun ProviderId.keyNote(): String? = when (this) {
    ProviderId.MISTRAL -> "Free Experiment plan at console.mistral.ai. Mistral may use what you send to improve its models. Saba is the model built for Arabic."
    ProviderId.OPENROUTER -> "Key at openrouter.ai. Only free models are offered; they have daily request limits, and some may keep prompts for training."
    else -> null
}

@Composable
private fun PrivacyNotice() {
    Text(
        "Privacy: message text is sent only to the provider you configured. Free API tiers may use submitted text to improve the provider's products. Nothing is stored on disk except your encrypted keys and these settings.",
        style = MaterialTheme.typography.bodySmall,
    )
}

private fun ProviderError.describe(): String = when (this) {
    ProviderError.AUTH -> "key rejected (401/403)"
    ProviderError.RATE_LIMITED -> "rate limited (429), try later"
    ProviderError.NOT_FOUND -> "not found (404), check the model ID"
    ProviderError.BAD_REQUEST -> "request rejected (400). If thinking level is set, try Off"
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

private fun FailureReason.describe(): String = when (this) {
    is FailureReason.Provider -> error.describe()
    is FailureReason.Validation -> "output failed validation (${failure.name.lowercase().replace('_', ' ')})"
}
