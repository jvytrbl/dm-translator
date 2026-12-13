package io.github.jvytrbl.dmtranslator.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.ui.theme.Dm
import io.github.jvytrbl.dmtranslator.ui.theme.DmType

enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Home", DmIcons.Home),
    TRANSLATORS("Translators", DmIcons.Translators),
    OPTIONS("Options", DmIcons.Options),
    USAGE("Usage", DmIcons.Usage),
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

    val haze = rememberHazeState()
    CompositionLocalProvider(LocalHaze provides haze) {
        Box(Modifier.fillMaxSize().background(Dm.Ink)) {
            Box(Modifier.fillMaxSize().hazeSource(haze)) {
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
                                .statusBarsPadding().navigationBarsPadding().padding(horizontal = 26.dp),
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
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 22.dp, end = 22.dp, bottom = 92.dp),
            ) { data ->
                Snackbar(data, shape = Dm.Shape, containerColor = Dm.GlassMenu.copy(alpha = 0.96f), contentColor = Dm.Text)
            }
            TabBar(
                current = tab,
                onSelect = { tab = it; page = null },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 22.dp, end = 22.dp, bottom = 16.dp),
            )
        }
    }
}

private val ActiveRim = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.08f)))

/** Floating frosted bar. The active tab widens and shows its name. */
@Composable
private fun TabBar(current: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    Glass(modifier.fillMaxWidth(), shape = Dm.ShapeBar, frosted = true) {
        Row(Modifier.padding(5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Tab.entries.forEach { t ->
                val on = t == current
                val weight by animateFloatAsState(if (on) 2f else 1f, tween(260, easing = EaseOut), label = "tab")
                val base = Modifier.weight(weight).clip(Dm.ShapeTab)
                    .selectable(on, role = Role.Tab) { onSelect(t) }
                    .let { if (on) it.background(Dm.GlassAccent).border(0.75.dp, ActiveRim, Dm.ShapeTab) else it }
                Row(base.padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Icon(t.icon, contentDescription = if (on) null else t.label, tint = if (on) Dm.Text else Dm.Muted, modifier = Modifier.size(21.dp))
                    if (on) {
                        Spacer(Modifier.width(7.dp))
                        Text(t.label, style = DmType.Small.copy(fontWeight = DmType.Item.fontWeight), color = Dm.Text, maxLines = 1)
                    }
                }
            }
        }
    }
}

private fun mutableTab() = androidx.compose.runtime.mutableStateOf(Tab.HOME)
private fun mutableStringOrNull() = androidx.compose.runtime.mutableStateOf<String?>(null)
