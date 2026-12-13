package io.github.jvytrbl.dmtranslator.outgoing

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.jvytrbl.dmtranslator.DmTranslatorApp
import io.github.jvytrbl.dmtranslator.MainActivity
import io.github.jvytrbl.dmtranslator.core.translate.TargetLang
import io.github.jvytrbl.dmtranslator.ui.theme.DmTranslatorTheme

/**
 * Entry point for the text-selection menu. Text arriving here comes from another app, so it is
 * untrusted: it only ever goes through TranslationService (sanitize, cap, validate).
 */
abstract class ProcessTextActivity : ComponentActivity() {
    protected abstract val target: TargetLang

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as DmTranslatorApp).container
        val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
        // Without a caller waiting for a result, replacing is impossible: treat it as read-only.
        val readOnly = intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false) || callingActivity == null
        setContent {
            DmTranslatorTheme {
                val vm: OutgoingViewModel = viewModel { OutgoingViewModel(container, text, target) }
                OutgoingScreen(
                    vm = vm,
                    target = target,
                    readOnly = readOnly,
                    onUse = ::returnTranslation,
                    onCopy = ::copyAndClose,
                    onCancel = ::cancel,
                    onOpenSettings = ::openSettings,
                )
            }
        }
    }

    private fun returnTranslation(translated: String) {
        setResult(RESULT_OK, Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, translated))
        finish()
    }

    private fun copyAndClose(translated: String) {
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("Translation", translated))
        // Android 13+ shows its own "copied" confirmation.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
        }
        cancel()
    }

    private fun cancel() {
        setResult(RESULT_CANCELED)
        finish()
    }

    private fun openSettings() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        cancel()
    }
}

class ToGulfArabicActivity : ProcessTextActivity() {
    override val target = TargetLang.GULF_ARABIC
}

class ToChineseActivity : ProcessTextActivity() {
    override val target = TargetLang.MANDARIN
}
