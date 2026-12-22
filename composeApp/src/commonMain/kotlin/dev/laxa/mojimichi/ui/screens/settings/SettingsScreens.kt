package dev.laxa.mojimichi.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.laxa.mojimichi.core.model.Lang
import dev.laxa.mojimichi.core.stroke.Strictness
import dev.laxa.mojimichi.data.backup.BackupException
import dev.laxa.mojimichi.data.backup.BackupFile
import dev.laxa.mojimichi.data.backup.BackupManager
import dev.laxa.mojimichi.data.backup.BackupProblem
import dev.laxa.mojimichi.data.backup.RestoreMode
import dev.laxa.mojimichi.data.dict.Attribution
import dev.laxa.mojimichi.data.dict.DictionaryRepository
import dev.laxa.mojimichi.data.dict.LanguageCoverage
import dev.laxa.mojimichi.data.user.AppSettings
import dev.laxa.mojimichi.data.user.ReviewOrder
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.data.user.ThemeMode
import dev.laxa.mojimichi.platform.BackupStorage
import dev.laxa.mojimichi.platform.DocumentPicker
import dev.laxa.mojimichi.platform.Edition
import dev.laxa.mojimichi.platform.Links
import dev.laxa.mojimichi.platform.SpeechService
import dev.laxa.mojimichi.study.AppClock
import dev.laxa.mojimichi.study.StudyService
import dev.laxa.mojimichi.ui.components.BackTopBar
import dev.laxa.mojimichi.ui.components.Loading
import dev.laxa.mojimichi.ui.components.Panel
import dev.laxa.mojimichi.ui.components.SectionTitle
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Instant

class SettingsViewModel(private val repo: SettingsRepository, private val service: StudyService) : ViewModel() {
    val settings: StateFlow<AppSettings?> = repo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun update(transform: (AppSettings) -> AppSettings) = viewModelScope.launch {
        repo.update(transform)
        service.sync()
    }

    fun setLearnComponents(on: Boolean) = viewModelScope.launch { service.setLearnComponents(on) }

    fun setVacation(on: Boolean) = viewModelScope.launch { if (on) service.startVacation() else service.endVacation() }
}

@Composable
fun SettingsScreen(onBackup: () -> Unit, onAbout: () -> Unit, vm: SettingsViewModel = koinViewModel()) {
    val st by vm.settings.collectAsState()
    val settings = st ?: return Loading()
    val s = LocalStrings.current
    val speech = koinInject<SpeechService>()
    val voice by speech.available.collectAsState()
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Text(s.settingsTitle, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 8.dp))

        SectionTitle(s.sectionLanguage)
        Choice(s.appLanguage, Lang.entries, settings.appLang, s::language) { v -> vm.update { it.copy(appLang = v) } }
        Choice(s.meaningLanguage, Lang.meaningLanguages, settings.meaningLang, s::language) { v -> vm.update { it.copy(meaningLang = v) } }
        if (settings.meaningLang == Lang.Indonesian) {
            Toggle(s.acceptEnglish, s.acceptEnglishBody, settings.acceptEnglishWhileDraft) { v -> vm.update { it.copy(acceptEnglishWhileDraft = v) } }
        }

        SectionTitle(s.sectionStudy)
        Choice(s.dailyNewLimit, listOf(5, 10, 15, 20, 30, 50, AppSettings.NO_LIMIT), settings.dailyNewLimit, { if (it >= AppSettings.NO_LIMIT) s.off else "$it" }, s.dailyNewLimitBody) { v -> vm.update { it.copy(dailyNewLimit = v) } }
        Choice(s.lessonBatch, listOf(3, 5, 7, 10), settings.lessonBatchSize, { "$it" }) { v -> vm.update { it.copy(lessonBatchSize = v) } }
        Choice(s.seedLimit, listOf(50, 75, 100, 150, 200, 9999), settings.seedLimit, { if (it >= 9999) s.off else "$it" }, s.seedLimitBody) { v ->
            vm.update { it.copy(seedLimit = v) }
        }
        Choice(s.retention, listOf(0.85, 0.88, 0.9, 0.92, 0.95), settings.desiredRetention, { "${(it * 100).toInt()}%" }, s.retentionBody) { v ->
            vm.update { it.copy(desiredRetention = v) }
        }
        Choice(s.reviewOrder, ReviewOrder.entries, settings.reviewOrder, s::reviewOrderName) { v -> vm.update { it.copy(reviewOrder = v) } }
        Toggle(s.extraVocab, s.extraVocabBody, settings.extraVocabulary) { v -> vm.update { it.copy(extraVocabulary = v) } }
        Toggle(s.learnComponents, s.learnComponentsBody, settings.learnComponents) { v -> vm.setLearnComponents(v) }
        Toggle(s.vacation, s.vacationBody, settings.vacationStartedAt > 0) { v -> vm.setVacation(v) }

        SectionTitle(s.sectionWriting)
        Toggle(s.writingEnabled, s.writingEnabledBody, settings.writingEnabled) { v -> vm.update { it.copy(writingEnabled = v) } }
        Choice(s.strictnessTitle, Strictness.entries, settings.writingStrictness, s::strictness) { v -> vm.update { it.copy(writingStrictness = v) } }
        Toggle(s.writingFreehand, s.writingFreehandBody, settings.writingFreehand) { v -> vm.update { it.copy(writingFreehand = v) } }
        if (settings.writingEnabled) {
            Choice(s.writingDailyLimit, listOf(3, 5, 10, 15, 20), settings.writingDailyLimit, { "$it" }, s.writingDailyLimitBody) { v ->
                vm.update { it.copy(writingDailyLimit = v) }
            }
            Choice(s.writingSeedLimit, listOf(15, 30, 50, 100, 9999), settings.writingSeedLimit, { if (it >= 9999) s.off else "$it" }, s.writingSeedLimitBody) { v ->
                vm.update { it.copy(writingSeedLimit = v) }
            }
        }

        SectionTitle(s.sectionExams)
        Choice(s.examSeconds, listOf(20, 30, 60, 0), settings.examSeconds, { if (it == 0) s.off else "$it s" }) { v -> vm.update { it.copy(examSeconds = v) } }
        Choice(s.examPass, listOf(85, 90, 95), settings.examPassPercent, { "$it%" }) { v -> vm.update { it.copy(examPassPercent = v) } }
        Choice(s.verificationsPerDay, listOf(20, 40, 60, 100), settings.verificationsPerDay, { "$it" }) { v -> vm.update { it.copy(verificationsPerDay = v) } }

        SectionTitle(s.sectionAppearance)
        Choice(s.themeTitle, ThemeMode.entries, settings.theme, s::themeName) { v -> vm.update { it.copy(theme = v) } }

        SectionTitle(s.sectionNotifications)
        Toggle(s.reminders, s.remindersBody, settings.remindersEnabled) { v -> vm.update { it.copy(remindersEnabled = v) } }

        SectionTitle(s.sectionAudio)
        Toggle(s.autoplay, null, settings.autoplayAudio) { v -> vm.update { it.copy(autoplayAudio = v) } }
        if (!voice) {
            Text(s.voiceMissing, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = speech::installVoice) { Text(s.installVoice) }
        }

        SectionTitle(s.sectionData)
        Link(s.backupAndRestore, onBackup)
        Link(s.dataSources, onAbout)
        koinInject<Edition>().SettingsExtras()
        Box(Modifier.height(32.dp))
    }
}

@Composable
private fun Toggle(title: String, body: String?, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!value) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (body != null) Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(value, onChange)
    }
}

@Composable
private fun <T> Choice(title: String, options: List<T>, value: T, label: (T) -> String, body: String? = null, onChange: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (body != null) Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(label(value), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = {
                Column {
                    options.forEach { o ->
                        Row(Modifier.fillMaxWidth().clickable { onChange(o); open = false }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(o == value, { onChange(o); open = false })
                            Text(label(o))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(LocalStrings.current.close) } },
        )
    }
}

@Composable
private fun Link(title: String, onClick: () -> Unit) {
    Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp))
    HorizontalDivider()
}

// ====================================================================== backup

data class PendingRestore(val file: BackupFile)

class BackupViewModel(
    private val backup: BackupManager,
    private val settings: SettingsRepository,
    private val service: StudyService,
    private val clock: AppClock,
) : ViewModel() {
    val state = settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val snapshots = MutableStateFlow<List<String>>(emptyList())
    val pending = MutableStateFlow<PendingRestore?>(null)
    val message = MutableStateFlow<String?>(null)

    init { refresh() }

    private fun refresh() = viewModelScope.launch { snapshots.value = backup.snapshots() }

    suspend fun exportBytes(): ByteArray = backup.export()
    fun fileName() = backup.fileName(clock.now())
    fun markExported() = viewModelScope.launch { backup.markExported() }

    fun open(bytes: ByteArray, unreadable: String, tooNew: String) {
        try {
            pending.value = PendingRestore(backup.read(bytes))
        } catch (e: BackupException) {
            message.value = if (e.problem is BackupProblem.TooNew) tooNew else unreadable
        }
    }

    fun openSnapshot(name: String, unreadable: String) = viewModelScope.launch {
        val file = runCatching { backup.readSnapshot(name) }.getOrNull()
        if (file == null) message.value = unreadable else pending.value = PendingRestore(file)
    }

    fun restore(mode: RestoreMode, alsoSettings: Boolean, done: String) = viewModelScope.launch {
        val p = pending.value ?: return@launch
        backup.restore(p.file, mode, alsoSettings)
        service.sync()
        pending.value = null
        message.value = done
        refresh()
    }

    /** Remembers the folder and backs up into it right away, rather than at the next daily run. */
    fun setFolder(uri: String, ok: String, failed: String) = viewModelScope.launch {
        settings.update { it.copy(backupFolderUri = uri) }
        message.value = if (backup.backupToFolder()) ok else failed
    }

    fun backupToFolder(ok: String, failed: String) = viewModelScope.launch {
        message.value = if (backup.backupToFolder()) ok else failed
    }

    fun preview(file: BackupFile) = backup.preview(file)
}

@Composable
fun BackupScreen(onBack: () -> Unit, vm: BackupViewModel = koinViewModel()) {
    val s = LocalStrings.current
    val picker = koinInject<DocumentPicker>()
    val st by vm.state.collectAsState()
    val snapshots by vm.snapshots.collectAsState()
    val pending by vm.pending.collectAsState()
    val message by vm.message.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.message.value = null } }
    fun date(ms: Long) = if (ms <= 0) s.never else Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.currentSystemDefault()).let {
        "${it.date} ${it.hour.toString().padStart(2, '0')}:${it.minute.toString().padStart(2, '0')}"
    }

    Scaffold(topBar = { BackTopBar(s.backupAndRestore, onBack) }, snackbarHost = { SnackbarHost(snackbar) }) { pad ->
        val settings = st ?: return@Scaffold Loading(Modifier.padding(pad))
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(s.backupExplain, style = MaterialTheme.typography.bodyMedium)
            Panel {
                Text("${s.lastSnapshot}: ${date(settings.lastSnapshotAt)}")
                Text("${s.lastExport}: ${date(settings.lastExportAt)}")
                Text("${s.lastFolderBackup}: ${date(settings.lastFolderBackupAt)}")
            }
            Button(onClick = {
                scope.launch {
                    val bytes = vm.exportBytes()
                    picker.createDocument(vm.fileName(), bytes) { ok -> if (ok) { vm.markExported(); vm.message.value = s.exportDone } }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(s.exportNow) }

            SectionTitle(s.lastFolderBackup)
            if (settings.backupFolderUri == null) Text(s.folderNotSet, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { picker.pickFolder { uri -> if (uri != null) vm.setFolder(uri, s.folderBackupDone, s.folderBackupFailed) } }, modifier = Modifier.fillMaxWidth()) { Text(s.chooseFolder) }
            if (settings.backupFolderUri != null) {
                OutlinedButton(onClick = { vm.backupToFolder(s.folderBackupDone, s.folderBackupFailed) }, modifier = Modifier.fillMaxWidth()) { Text(s.backupToFolderNow) }
            }

            SectionTitle(s.restoreTitle)
            OutlinedButton(onClick = { picker.openDocument { bytes -> if (bytes != null) vm.open(bytes, s.backupUnreadable, s.backupTooNew) } }, modifier = Modifier.fillMaxWidth()) {
                Text(s.restoreFromFile)
            }
            SectionTitle(s.snapshots)
            if (snapshots.isEmpty()) Text(s.noSnapshots, style = MaterialTheme.typography.bodyMedium)
            snapshots.forEach { name ->
                Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().clickable { vm.openSnapshot(name, s.backupUnreadable) }.padding(vertical = 10.dp))
                HorizontalDivider()
            }
        }
    }

    pending?.let { p ->
        val preview = vm.preview(p.file)
        var mode by remember { mutableStateOf(RestoreMode.Replace) }
        var alsoSettings by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { vm.pending.value = null },
            title = { Text(s.restoreTitle) },
            text = {
                Column {
                    Text(date(preview.createdAt), style = MaterialTheme.typography.titleSmall)
                    Text(s.restorePreview(preview.level, preview.cards, preview.reviews, preview.device))
                    listOf(RestoreMode.Replace to (s.restoreReplace to s.restoreReplaceBody), RestoreMode.Merge to (s.restoreMerge to s.restoreMergeBody)).forEach { (m, text) ->
                        Row(Modifier.fillMaxWidth().clickable { mode = m }.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(mode == m, { mode = m })
                            Column {
                                Text(text.first, style = MaterialTheme.typography.bodyLarge)
                                Text(text.second, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (mode == RestoreMode.Merge) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(alsoSettings, { alsoSettings = it })
                            Text(s.alsoRestoreSettings)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.restore(mode, alsoSettings || mode == RestoreMode.Replace, s.restoreDone) }) { Text(s.restoreConfirm) } },
            dismissButton = { TextButton(onClick = { vm.pending.value = null }) { Text(s.cancel) } },
        )
    }
}

// ====================================================================== about

class AboutViewModel(dict: DictionaryRepository) : ViewModel() {
    val attributions = MutableStateFlow<List<Attribution>>(emptyList())
    val dataVersion = MutableStateFlow<String?>(null)
    val coverage = MutableStateFlow<List<LanguageCoverage>>(emptyList())

    init {
        viewModelScope.launch {
            attributions.value = dict.attributions()
            dataVersion.value = dict.meta("data_version")
            coverage.value = dict.coverage()
        }
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit, onLibraries: () -> Unit, vm: AboutViewModel = koinViewModel()) {
    val s = LocalStrings.current
    val links = koinInject<Links>()
    val storage = koinInject<BackupStorage>()
    val attributions by vm.attributions.collectAsState()
    val dataVersion by vm.dataVersion.collectAsState()
    val coverage by vm.coverage.collectAsState()
    Scaffold(topBar = { BackTopBar(s.about, onBack) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(s.appName, style = MaterialTheme.typography.headlineMedium)
            Text(s.version(storage.appVersion) + (dataVersion?.let { " · data $it" } ?: ""), style = MaterialTheme.typography.bodyMedium)
            Text(s.aboutBody, style = MaterialTheme.typography.bodyLarge)
            if (coverage.isNotEmpty()) {
                SectionTitle(s.coverageTitle)
                coverage.forEach { c ->
                    Column {
                        Text(Lang.entries.firstOrNull { it.code == c.lang }?.let(s::language) ?: c.lang, style = MaterialTheme.typography.titleSmall)
                        val course = c.course
                        Text(
                            if (course == null) s.coverageSource
                            else s.coverageMeanings(course.donePercent, c.meanings.getValue("common_words").donePercent, c.meanings.getValue("all_words").donePercent, course.reviewedPercent),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        c.mnemonics?.let { Text(s.coverageMnemonics(it.donePercent, it.reviewedPercent), style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            SectionTitle(s.dataSources)
            attributions.forEach { a ->
                Panel(onClick = { links.open(a.url) }) {
                    Text(a.name, style = MaterialTheme.typography.titleSmall)
                    Text(a.license, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    if (!a.text.startsWith("See ")) Text(a.text, style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(s.licenseNote, style = MaterialTheme.typography.bodySmall)
            Link(s.openSourceLibraries, onLibraries)
        }
    }
}
