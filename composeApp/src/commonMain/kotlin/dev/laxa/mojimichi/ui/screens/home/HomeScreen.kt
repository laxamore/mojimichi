package dev.laxa.mojimichi.ui.screens.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.laxa.mojimichi.core.srs.DAY_MS
import dev.laxa.mojimichi.core.srs.Stage
import dev.laxa.mojimichi.data.user.AppSettings
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.data.user.StudyRepository
import dev.laxa.mojimichi.study.AppClock
import dev.laxa.mojimichi.study.Dashboard
import dev.laxa.mojimichi.study.StudyService
import dev.laxa.mojimichi.ui.components.Bars
import dev.laxa.mojimichi.ui.components.Dot
import dev.laxa.mojimichi.ui.components.Loading
import dev.laxa.mojimichi.ui.components.Panel
import dev.laxa.mojimichi.ui.components.RowSpacer
import dev.laxa.mojimichi.ui.components.SectionTitle
import dev.laxa.mojimichi.ui.components.relativeTime
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import dev.laxa.mojimichi.ui.theme.Studio
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel

data class HomeState(val dashboard: Dashboard, val settings: AppSettings, val now: Long, val backupOverdue: Boolean)

class HomeViewModel(
    private val service: StudyService,
    private val study: StudyRepository,
    settings: SettingsRepository,
    private val clock: AppClock,
) : ViewModel() {
    private val _state = MutableStateFlow<HomeState?>(null)
    val state: StateFlow<HomeState?> = _state

    init {
        viewModelScope.launch { service.sync() }
        val ticker = flow { while (true) { emit(clock.now()); delay(60_000) } }
        viewModelScope.launch {
            combine(settings.settings, study.allCardsFlow(), ticker) { s, _, now -> s to now }.collectLatest { (s, now) ->
                val lastOffDevice = maxOf(s.lastExportAt, s.lastFolderBackupAt)
                val overdue = now - lastOffDevice > 7 * DAY_MS && study.reviewCount() > 50
                _state.value = HomeState(service.dashboard(), s, now, overdue)
            }
        }
    }
}

@Composable
fun HomeScreen(
    onLessons: () -> Unit,
    onReviews: () -> Unit,
    onWritingLessons: () -> Unit,
    onWritingReviews: () -> Unit,
    onPlacement: () -> Unit,
    onStats: () -> Unit,
    onLevel: (Int) -> Unit,
    onBackup: () -> Unit,
    onLeeches: () -> Unit,
    vm: HomeViewModel = koinViewModel(),
) {
    val state by vm.state.collectAsState()
    val st = state ?: return Loading()
    val s = LocalStrings.current
    val d = st.dashboard
    val colors = Studio.colors
    LaunchedEffect(st.settings.pendingPlacement) { if (st.settings.pendingPlacement) onPlacement() }

    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.appName, style = MaterialTheme.typography.headlineMedium)
                Text(s.level(d.level), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            }
            IconButton(onClick = onStats) { Icon(Icons.Outlined.BarChart, contentDescription = s.stats) }
        }

        Panel(Modifier.padding(top = 12.dp), onClick = { onLevel(d.level) }) {
            val p = d.levelProgress
            LinearProgressIndicator(
                progress = { if (p.neededKanji == 0) 1f else p.passedKanji.toFloat() / p.neededKanji },
                modifier = Modifier.fillMaxWidth().height(8.dp),
            )
            Text(s.levelProgress(p.passedKanji, p.neededKanji, p.totalKanji), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        }

        if (st.settings.vacationStartedAt > 0) Notice(s.vacationActive)

        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionCard(
                title = s.lessons, count = d.lessonsAvailable, color = colors.kanji, button = s.startLessons,
                enabled = d.lessonsAvailable > 0, onClick = onLessons, modifier = Modifier.weight(1f),
                footer = when {
                    d.pausedForWorkload -> s.lessonsPaused
                    d.dailyLimitReached -> s.dailyLimitReached
                    d.lessonsAvailable == 0 -> s.noLessons
                    else -> null
                },
            )
            ActionCard(
                title = s.reviews, count = d.reviewsDue, color = colors.word, button = s.startReviews,
                enabled = d.reviewsDue > 0 && st.settings.vacationStartedAt == 0L, onClick = onReviews, modifier = Modifier.weight(1f),
                footer = if (d.reviewsDue == 0) d.nextReviewAt?.let { s.nextReview(relativeTime(it, st.now, s)) } ?: s.noReviews else null,
            )
        }
        if (d.pausedForWorkload) Notice(s.lessonsPausedBody(st.settings.seedLimit))

        if (st.settings.writingEnabled && (d.writingLessons > 0)) {
            Panel(Modifier.padding(top = 12.dp), onClick = onWritingLessons) {
                Text("${s.writingLessons}: ${d.writingLessons}", style = MaterialTheme.typography.titleMedium)
            }
        }
        if (st.settings.writingEnabled && d.writingPaused) Notice(s.writingPausedBody(st.settings.writingSeedLimit))
        if (st.settings.writingEnabled && d.writingDailyLimitReached) {
            Text(s.writingDailyLimitReached, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        }
        if (st.settings.writingEnabled) {
            TextButton(onClick = onWritingReviews) { Text(s.writingReviews) }
        }

        if (st.backupOverdue) {
            Panel(Modifier.padding(top = 12.dp), onClick = onBackup) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    RowSpacer()
                    Text(s.backupWarning, style = MaterialTheme.typography.titleSmall)
                }
                Text(s.backupWarningBody, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (d.awaitingVerification > 0) Notice(s.awaitingVerification(d.awaitingVerification))
        if (d.leeches > 0) TextButton(onClick = onLeeches) { Text(s.leeches(d.leeches)) }

        SectionTitle(s.forecast24h)
        Bars(d.forecastHours, labels = listOf("0", "", "", "", "", "", "6", "", "", "", "", "", "12", "", "", "", "", "", "18", "", "", "", "", ""))
        SectionTitle(s.forecastWeek)
        Bars(d.forecastDays, color = MaterialTheme.colorScheme.tertiary)

        SectionTitle(s.studyStatus)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Stage.entries.filter { it != Stage.Lesson }.forEach { stage ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Dot(colors.stages.getValue(stage))
                    Text("${d.stageCounts[stage] ?: 0}", style = MaterialTheme.typography.titleMedium)
                    Text(s.stage(stage), style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        Panel(Modifier.padding(top = 20.dp), onClick = onPlacement) {
            Text(s.skipAhead, style = MaterialTheme.typography.titleMedium)
            Text(s.skipAheadBody, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ActionCard(
    title: String,
    count: Int,
    color: Color,
    button: String,
    enabled: Boolean,
    onClick: () -> Unit,
    footer: String?,
    modifier: Modifier = Modifier,
) {
    Surface(modifier, shape = RoundedCornerShape(20.dp), color = color) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White)
            Text("$count", style = MaterialTheme.typography.displayMedium, color = Color.White)
            Button(
                onClick = onClick,
                enabled = enabled,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = color),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(button, maxLines = 1) }
            if (footer != null) Text(footer, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.9f), modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun Notice(text: String) {
    Surface(Modifier.fillMaxWidth().padding(top = 12.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}
