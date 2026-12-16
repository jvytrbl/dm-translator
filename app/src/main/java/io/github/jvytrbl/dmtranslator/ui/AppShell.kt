package io.github.jvytrbl.dmtranslator.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.ui.theme.Dm
import io.github.jvytrbl.dmtranslator.ui.theme.DmType

enum class Tab(val label: String) {
    HOME("Home"),
    TRANSLATORS("Translators"),
    OPTIONS("Options"),
    USAGE("Usage"),
}

/** A page opened from a tab. Stored as a string so it survives rotation. */
private object Page {
    const val SETUP = "setup"
    const val PRIVACY = "privacy"
    fun provider(id: ProviderId) = "provider:${id.name}"
    fun providerOf(page: String?): ProviderId? =
        page?.removePrefix("provider:")?.takeIf { page.startsWith("provider:") }?.let { n -> ProviderId.entries.firstOrNull { it.name == n } }
}

/** Navigation the screens can call. */
class Nav(
    val openProvider: (ProviderId) -> Unit,
    val openSetup: () -> Unit,
    val openPrivacy: () -> Unit,
    val goTo: (Tab) -> Unit,
)

@Composable
fun AppShell(vm: SettingsViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableTab() }
    var page by rememberSaveable { mutableStringOrNull() }

    LaunchedEffect(Unit) { vm.refreshQuota() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    BackHandler(enabled = page != null || tab != Tab.HOME) {
        if (page != null) page = null else tab = Tab.HOME
    }

    val nav = remember {
        Nav(
            openProvider = { page = Page.provider(it); tab = Tab.TRANSLATORS },
            openSetup = { page = Page.SETUP; tab = Tab.OPTIONS },
            openPrivacy = { page = Page.PRIVACY; tab = Tab.OPTIONS },
            goTo = { page = null; tab = it },
        )
    }

    run {
        Box(Modifier.fillMaxSize().background(Dm.Ink)) {
            Box(Modifier.fillMaxSize()) {
                Aura()
                val s = settings
                if (s != null) {
                    AnimatedContent(
                        targetState = tab to page,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                        label = "screen",
                    ) { (t, p) ->
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                                .statusBarsPadding().navigationBarsPadding().padding(horizontal = 22.dp),
                        ) {
                            val provider = Page.providerOf(p)
                            when {
                                provider != null -> ProviderPage(provider, s, vm, onBack = { page = null })
                                p == Page.SETUP -> SetupPage(s, nav, onBack = { page = null })
                                p == Page.PRIVACY -> PrivacyPage(onBack = { page = null })
                                t == Tab.HOME -> HomeScreen(s, vm, nav)
                                t == Tab.TRANSLATORS -> TranslatorsScreen(s, vm, nav)
                                t == Tab.OPTIONS -> OptionsScreen(s, vm, nav)
                                t == Tab.USAGE -> UsageScreen(s, vm)
                            }
                            TabBarClearance()
                        }
                    }
                }
            }
            SnackbarHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 22.dp, end = 22.dp, bottom = 80.dp),
            ) { data ->
                Snackbar(data, shape = Dm.ShapeInner, containerColor = Dm.Text, contentColor = Dm.Ink)
            }
            TabBar(
                current = tab,
                onSelect = { tab = it; page = null },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/**
 * Docked at the bottom, edge to edge, under a thin rule. Each tab is a dot and a mono label;
 * the current one has a red dot and bright text.
 */
@Composable
private fun TabBar(current: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().background(Dm.Ink)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Dm.Line))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp)) {
            Tab.entries.forEach { t ->
                val on = t == current
                val dot by animateColorAsState(if (on) Dm.Accent else Color.Transparent, tween(200), label = "dot")
                Column(
                    Modifier.weight(1f).selectable(on, role = Role.Tab) { onSelect(t) }.padding(top = 12.dp, bottom = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(8.dp).clip(Dm.ShapeDot).background(dot).border(1.3.dp, if (on) Dm.Accent else Dm.Faint, Dm.ShapeDot))
                    Spacer(Modifier.height(7.dp))
                    Text(t.label.uppercase(), style = DmType.Tag, color = if (on) Dm.Text else Dm.Muted, maxLines = 1)
                }
            }
        }
    }
}

private fun mutableTab() = androidx.compose.runtime.mutableStateOf(Tab.HOME)
private fun mutableStringOrNull() = androidx.compose.runtime.mutableStateOf<String?>(null)
