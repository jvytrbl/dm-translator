package io.github.jvytrbl.dmtranslator

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.jvytrbl.dmtranslator.ui.SettingsScreen
import io.github.jvytrbl.dmtranslator.ui.SettingsViewModel
import io.github.jvytrbl.dmtranslator.ui.theme.DmTranslatorTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as DmTranslatorApp).container
        setContent {
            DmTranslatorTheme {
                val vm: SettingsViewModel = viewModel { SettingsViewModel(container) }
                SettingsScreen(vm)
            }
        }
    }
}
