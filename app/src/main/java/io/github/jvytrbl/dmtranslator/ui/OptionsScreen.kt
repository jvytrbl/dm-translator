package io.github.jvytrbl.dmtranslator.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.jvytrbl.dmtranslator.settings.AppSettings
import io.github.jvytrbl.dmtranslator.ui.theme.Dm
import io.github.jvytrbl.dmtranslator.ui.theme.DmType

@Composable
fun OptionsScreen(s: AppSettings, vm: SettingsViewModel, nav: Nav) {
    val serviceOn = rememberServiceEnabled()

    Brand()
    ScreenTitle("Options")

    GroupLabel("Friends’ messages", n = 1)
    ToggleRow("Quick mode", "Faster. Skips the slang notes; tap “more” on one to get them.", s.quickMode, vm::setQuickMode)
    ToggleRow("Show how to say it", "Pronunciation under each message.", s.pronunciation, vm::setPronunciation)
    ToggleRow("Arabic in English letters", "Also catches Arabizi like 3ndi. May catch some English.", s.arabiziEnabled, vm::setArabizi)

    Spacer(Modifier.height(22.dp))
    GroupLabel("My replies", n = 2)
    ToggleRow("Double-check my reply", "Shows it back in English. 1 extra request.", s.backTranslationEnabled, vm::setBackTranslation)
    ToggleRow("Second opinion", "Asks another translator when a message is unclear. 1 extra request.", s.compareEnabled, vm::setCompare)

    Spacer(Modifier.height(22.dp))
    GroupLabel("Speed", n = 3)
    ToggleRow(
        "Fastest wins",
        "Asks your top 2 translators at once and uses the first good answer. Up to 2× requests.",
        s.fastestWins,
        vm::setFastestWins,
    )

    Spacer(Modifier.height(22.dp))
    GroupLabel("App", n = 4)
    LinkRow(
        "Setup",
        if (serviceOn) "Reading Instagram and TikTok is on" else "Reading Instagram and TikTok is off",
        onClick = nav.openSetup,
        detailColor = if (serviceOn) Dm.Muted else Dm.Amber,
    )
    LinkRow("Privacy", "What is sent, what is kept", onClick = nav.openPrivacy)
}

@Composable
fun PrivacyPage(onBack: () -> Unit) {
    BackRow("Options", onBack)
    ScreenTitle("Privacy")
    PrivacyBlock("What is sent", "Only the message text you translate, and only to the translator in use. Nothing goes anywhere else.")
    PrivacyBlock("What is kept", "Your keys (encrypted on this phone), these settings and daily request counts. Message text is never saved.")
    PrivacyBlock("Free plans", "Free tiers may use what you send to improve their models. Mistral's free plan and some OpenRouter free models say so.")
    PrivacyBlock("Rate limits", "The numbers on Home come from what each translator reports, and are kept only while the app runs.")
}

@Composable
private fun PrivacyBlock(title: String, body: String) {
    Text(title, style = DmType.Item, color = Dm.Text)
    Text(body, style = DmType.Body, color = Dm.Muted, modifier = Modifier.padding(top = 4.dp, bottom = 22.dp))
}
