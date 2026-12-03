package dev.laxa.mojimichi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.ItemType
import dev.laxa.mojimichi.core.model.Lang
import dev.laxa.mojimichi.data.user.AppSettings
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.platform.DictionaryInstaller
import dev.laxa.mojimichi.platform.ExternalLookup
import dev.laxa.mojimichi.platform.InstallState
import dev.laxa.mojimichi.ui.components.JText
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import dev.laxa.mojimichi.ui.i18n.stringsFor
import dev.laxa.mojimichi.ui.navigation.ComponentRoute
import dev.laxa.mojimichi.ui.navigation.DictionaryRoute
import dev.laxa.mojimichi.ui.navigation.HomeRoute
import dev.laxa.mojimichi.ui.navigation.KanjiRoute
import dev.laxa.mojimichi.ui.navigation.ListsRoute
import dev.laxa.mojimichi.ui.navigation.Route
import dev.laxa.mojimichi.ui.navigation.SettingsRoute
import dev.laxa.mojimichi.ui.navigation.StudyRoute
import dev.laxa.mojimichi.ui.navigation.WordRoute
import dev.laxa.mojimichi.ui.screens.onboarding.OnboardingScreen
import dev.laxa.mojimichi.ui.theme.MojimichiTheme
import org.koin.compose.koinInject

@Composable
fun App() {
    val settingsRepo = koinInject<SettingsRepository>()
    val installer = koinInject<DictionaryInstaller>()
    val settings by settingsRepo.settings.collectAsState(initial = null)
    val install by installer.state.collectAsState()
    LaunchedEffect(Unit) { installer.ensureInstalled() }

    val s = settings
    MojimichiTheme(s?.theme ?: dev.laxa.mojimichi.data.user.ThemeMode.System, japaneseInterface = s?.appLang == Lang.Japanese) {
        CompositionLocalProvider(
            LocalStrings provides stringsFor(s?.appLang ?: AppSettings().appLang),
            dev.laxa.mojimichi.ui.i18n.LocalMeaningLang provides (s?.meaningLang ?: AppSettings().meaningLang),
        ) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                when {
                    s == null || install !is InstallState.Ready -> Splash(install)
                    !s.onboarded -> OnboardingScreen()
                    else -> MainScaffold()
                }
            }
        }
    }
}

@Composable
private fun Splash(state: InstallState) {
    val strings = LocalStrings.current
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        JText("文字道", fontSize = 56.sp, color = MaterialTheme.colorScheme.primary)
        Text(strings.appName, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 8.dp))
        Text(strings.tagline, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when (state) {
            is InstallState.Installing -> {
                Text(strings.preparingDictionary, modifier = Modifier.padding(top = 32.dp, bottom = 8.dp))
                LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
            }
            is InstallState.Failed -> Text(
                "${strings.errorGeneric}\n${state.message}",
                modifier = Modifier.padding(top = 32.dp),
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
            else -> Unit
        }
    }
}

private data class Tab(val route: Route, val icon: ImageVector, val label: (dev.laxa.mojimichi.ui.i18n.Strings) -> String)

private val tabs = listOf(
    Tab(HomeRoute, Icons.Outlined.Home) { it.tabHome },
    Tab(StudyRoute, Icons.Outlined.School) { it.tabStudy },
    Tab(DictionaryRoute, Icons.Outlined.Search) { it.tabDictionary },
    Tab(ListsRoute, Icons.AutoMirrored.Outlined.List) { it.tabLists },
    Tab(SettingsRoute, Icons.Outlined.Settings) { it.tabSettings },
)

@Composable
private fun MainScaffold() {
    val nav = rememberNavController()
    val lookup = koinInject<ExternalLookup>()
    val pending by lookup.pending.collectAsState()
    LaunchedEffect(pending) { if (pending != null) nav.switchTab(DictionaryRoute) }

    val entry by nav.currentBackStackEntryAsState()
    val destination = entry?.destination
    val showBar = tabs.any { t -> destination?.hasRoute(t.route::class) == true }
    val strings = LocalStrings.current
    Scaffold(
        bottomBar = {
            if (showBar) {
                NavigationBar {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = destination?.hasRoute(tab.route::class) == true,
                            onClick = { nav.switchTab(tab.route) },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(tab.label(strings), maxLines = 1) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        // Consume what the navigation bar takes, so screens padding for the keyboard (which covers
        // the bar) don't reserve the bar's height on top of it.
        val bottom = PaddingValues(bottom = padding.calculateBottomPadding())
        AppNavHost(nav, Modifier.padding(bottom).consumeWindowInsets(bottom))
    }
}

fun NavHostController.switchTab(route: Route) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

fun NavHostController.openItem(key: ItemKey) {
    when (key.type) {
        ItemType.Kanji -> navigate(KanjiRoute(key.text))
        ItemType.Component -> navigate(ComponentRoute(key.text))
        ItemType.Word -> navigate(WordRoute(key.entSeq ?: return, key.text))
    }
}
