package dev.laxa.mojimichi.ui.screens.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.laxa.mojimichi.core.model.Lang
import dev.laxa.mojimichi.data.backup.BackupException
import dev.laxa.mojimichi.data.backup.BackupManager
import dev.laxa.mojimichi.data.backup.BackupProblem
import dev.laxa.mojimichi.data.backup.RestoreMode
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.platform.DocumentPicker
import dev.laxa.mojimichi.platform.Permissions
import dev.laxa.mojimichi.study.StudyService
import dev.laxa.mojimichi.ui.components.ColSpacer
import dev.laxa.mojimichi.ui.components.JText
import dev.laxa.mojimichi.ui.components.Panel
import dev.laxa.mojimichi.ui.components.SectionTitle
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * First launch: languages, then start at level 1, take the placement test, or restore a backup.
 * Choosing the placement test finishes onboarding and lands on the placement screen.
 */
@Composable
fun OnboardingScreen() {
    val settings = koinInject<SettingsRepository>()
    val backup = koinInject<BackupManager>()
    val picker = koinInject<DocumentPicker>()
    val study = koinInject<StudyService>()
    val permissions = koinInject<Permissions>()
    val scope = rememberCoroutineScope()
    val current by settings.settings.collectAsState(initial = null)
    val s = LocalStrings.current
    var error by remember { mutableStateOf<String?>(null) }

    fun finish(placement: Boolean) = scope.launch {
        permissions.requestNotifications()
        settings.update { it.copy(onboarded = true, pendingPlacement = placement) }
        study.sync()
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        JText("文字道", fontSize = 48.sp, color = MaterialTheme.colorScheme.primary)
        Text(s.welcomeTitle, style = MaterialTheme.typography.headlineMedium)
        Text(s.welcomeBody, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

        SectionTitle(s.appLanguage)
        LangChips(Lang.entries, current?.appLang) { lang -> scope.launch { settings.update { it.copy(appLang = lang) } } }
        SectionTitle(s.meaningLanguage)
        LangChips(Lang.meaningLanguages, current?.meaningLang) { lang -> scope.launch { settings.update { it.copy(meaningLang = lang) } } }
        if (current?.meaningLang == Lang.Indonesian) {
            Text(s.indonesianNote, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        ColSpacer(12.dp)
        Choice(s.startFresh, s.startFreshBody) { finish(placement = false) }
        Choice(s.takePlacement, s.takePlacementBody) { finish(placement = true) }
        Choice(s.restoreBackup, s.restoreBackupBody) {
            picker.openDocument { bytes ->
                if (bytes == null) return@openDocument
                scope.launch {
                    try {
                        backup.restore(backup.read(bytes), RestoreMode.Replace, alsoSettings = true)
                        settings.update { it.copy(onboarded = true) }
                        study.sync()
                    } catch (e: BackupException) {
                        error = if (e.problem is BackupProblem.TooNew) s.backupTooNew else s.backupUnreadable
                    }
                }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LangChips(languages: List<Lang>, selected: Lang?, onSelect: (Lang) -> Unit) {
    val s = LocalStrings.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        languages.forEach { lang ->
            FilterChip(selected = selected == lang, onClick = { onSelect(lang) }, label = { Text(s.language(lang)) })
        }
    }
}

@Composable
private fun Choice(title: String, body: String, onClick: () -> Unit) {
    Panel(onClick = onClick) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
    }
}
