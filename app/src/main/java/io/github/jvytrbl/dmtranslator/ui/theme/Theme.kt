package io.github.jvytrbl.dmtranslator.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable

/** The floating card and the "Translate with" sheet: the same neo-Swiss dark look as the app. */
@Composable
fun DmTranslatorTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = NeoSwissScheme, typography = NeoSwissTypography, content = content)
}
