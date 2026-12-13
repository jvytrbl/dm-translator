package io.github.jvytrbl.dmtranslator.outgoing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jvytrbl.dmtranslator.core.translate.TargetLang
import io.github.jvytrbl.dmtranslator.core.validate.SoftFlag

@Composable
fun OutgoingScreen(
    vm: OutgoingViewModel,
    target: TargetLang,
    readOnly: Boolean,
    onUse: (String) -> Unit,
    onCopy: (String) -> Unit,
    onCancel: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var askCopy by remember { mutableStateOf(false) }
    BackHandler(onBack = onCancel)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onCancel)
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            Modifier
                .padding(20.dp)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                // Swallow taps on the card so they don't count as "tap outside to cancel".
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Column(
                Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("→ " + target.label(), style = MaterialTheme.typography.titleMedium)
                when (val s = state) {
                    OutgoingUiState.Working -> Working("Translating…")
                    is OutgoingUiState.Error -> ErrorBody(s, onCancel, onOpenSettings)
                    is OutgoingUiState.Ready -> ReadyBody(
                        s,
                        onUse = { if (readOnly) askCopy = true else onUse(s.translation.text) },
                        onCancel = onCancel,
                    )
                }
            }
        }
    }

    val ready = state as? OutgoingUiState.Ready
    if (askCopy && ready != null) {
        AlertDialog(
            onDismissRequest = { askCopy = false },
            title = { Text("Can't replace text here") },
            text = { Text("This app doesn't let DM Translator replace the selected text. Copy the translation instead, then paste it yourself.") },
            confirmButton = { TextButton(onClick = { onCopy(ready.translation.text) }) { Text("Copy") } },
            dismissButton = { TextButton(onClick = { askCopy = false }) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun Working(label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun ReadyBody(s: OutgoingUiState.Ready, onUse: () -> Unit, onCancel: () -> Unit) {
    SelectionContainer {
        Text(s.translation.text, style = MaterialTheme.typography.headlineSmall)
    }
    Note("Translated in ${seconds(s.elapsedMs)}")
    if (SoftFlag.LENGTH_RATIO in s.translation.flags) {
        Note("The length looks unusual for this translation. Check the meaning below before using it.")
    }
    when (val b = s.back) {
        BackState.Off -> Unit
        BackState.Checking -> {
            HorizontalDivider()
            Working("Checking what it says…")
        }
        BackState.Unavailable -> {
            HorizontalDivider()
            Note("Couldn't check the meaning this time. The translation above is still OK to use.")
        }
        is BackState.Checked -> {
            HorizontalDivider()
            val r = b.result.result
            Text("This says: ${r.translation}", style = MaterialTheme.typography.bodyLarge)
            Note("Checked in ${seconds(b.elapsedMs)}")
            r.alternative?.let { Note("? Could also be read as: $it") }
            if (b.result.partial) Note("Only the first part of a long reply was checked.")
            if (SoftFlag.NOT_LIKELY_ENGLISH in r.flags) Note("The check result looks odd; read it with care.")
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onCancel) { Text("Cancel") }
        Button(onClick = onUse) { Text("Use it") }
    }
}

@Composable
internal fun ErrorBody(s: OutgoingUiState.Error, onClose: () -> Unit, onOpenSettings: () -> Unit) {
    Text(s.message(), style = MaterialTheme.typography.bodyLarge)
    Text("Your text hasn't been changed.", style = MaterialTheme.typography.bodySmall)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        if (s.error == OutgoingError.NO_KEY || s.error == OutgoingError.AUTH) {
            TextButton(onClick = onOpenSettings) { Text("Open settings") }
        }
        Button(onClick = onClose) { Text("Close") }
    }
}

@Composable
internal fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun OutgoingUiState.Error.message(): String = when (error) {
    OutgoingError.NO_KEY -> "No API key is available. Open DM Translator and save your key."
    OutgoingError.EMPTY -> "There's no text to translate. Select some text first."
    OutgoingError.TOO_LONG -> "That's too long to translate in one go (limit: ${maxChars ?: "?"} characters). Select a shorter part."
    OutgoingError.RATE_LIMITED -> "The translation service is busy (free-tier limit). Wait a minute and try again."
    OutgoingError.AUTH -> "The API key was rejected. Check it in DM Translator settings."
    OutgoingError.OFFLINE -> "Couldn't reach the translation service. Check your connection and try again."
    OutgoingError.SERVER -> "The translation service had a problem. Try again shortly."
    OutgoingError.BLOCKED -> "The translation service refused this text."
    OutgoingError.UNRELIABLE -> "Couldn't get a reliable translation, so nothing is shown."
    OutgoingError.BUDGET -> "Today's token budget is used up. Raise it or keep going today on the main page of DM Translator."
    OutgoingError.OTHER -> "Something went wrong with the translation request. Try again, or run Test connection in settings."
}

/** English name of a reply language, as shown on buttons and headers. */
internal fun TargetLang.label(): String = when (this) {
    TargetLang.GULF_ARABIC -> "Gulf Arabic"
    TargetLang.MANDARIN -> "Mandarin"
    TargetLang.CANTONESE -> "Cantonese"
    TargetLang.KOREAN -> "Korean"
    TargetLang.JAPANESE -> "Japanese"
}

internal fun seconds(ms: Long): String = "%.1f s".format(java.util.Locale.US, ms / 1000.0)
