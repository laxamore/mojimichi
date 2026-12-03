package dev.laxa.mojimichi.ui.screens.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.mikepenz.aboutlibraries.ui.compose.m3.LibrariesContainer
import com.mikepenz.aboutlibraries.ui.compose.rememberLibraries
import dev.laxa.mojimichi.platform.LibraryList
import dev.laxa.mojimichi.ui.components.BackTopBar
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import org.koin.compose.koinInject

/** The open-source libraries this build ships with and their licenses (generated at build time). */
@Composable
fun LibrariesScreen(onBack: () -> Unit) {
    val s = LocalStrings.current
    val source = koinInject<LibraryList>()
    val libraries by rememberLibraries { source.json().orEmpty() }
    Scaffold(topBar = { BackTopBar(s.openSourceLibraries, onBack) }) { pad ->
        LibrariesContainer(libraries, Modifier.fillMaxSize().padding(pad))
    }
}
