package io.github.jvytrbl.dmtranslator

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.jvytrbl.dmtranslator.ui.AppShell
import io.github.jvytrbl.dmtranslator.ui.SettingsViewModel
import io.github.jvytrbl.dmtranslator.ui.theme.DmAppTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Always dark: light status and navigation icons on the ink background.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val container = (application as DmTranslatorApp).container
        setContent {
            DmAppTheme {
                val vm: SettingsViewModel = viewModel { SettingsViewModel(container) }
                AppShell(vm)
            }
        }
    }
}
