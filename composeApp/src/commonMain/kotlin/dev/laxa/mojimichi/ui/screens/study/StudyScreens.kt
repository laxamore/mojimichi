package dev.laxa.mojimichi.ui.screens.study

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.ItemType
import dev.laxa.mojimichi.core.model.Skill
import dev.laxa.mojimichi.core.path.PathItem
import dev.laxa.mojimichi.core.path.Progression
import dev.laxa.mojimichi.core.srs.Card
import dev.laxa.mojimichi.core.srs.CardState
import dev.laxa.mojimichi.core.srs.DAY_MS
import dev.laxa.mojimichi.core.srs.Stage
import dev.laxa.mojimichi.data.dict.DictionaryRepository
import dev.laxa.mojimichi.data.dict.KanjiInfo
import dev.laxa.mojimichi.data.user.LevelSkipRecord
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.data.user.StudyRepository
import dev.laxa.mojimichi.study.AppClock
import dev.laxa.mojimichi.study.ExamAvailability
import dev.laxa.mojimichi.study.StudyService
import dev.laxa.mojimichi.ui.components.BackTopBar
import dev.laxa.mojimichi.ui.components.BigNumber
import dev.laxa.mojimichi.ui.components.EmptyState
import dev.laxa.mojimichi.ui.components.ItemTile
import dev.laxa.mojimichi.ui.components.JText
import dev.laxa.mojimichi.ui.components.Loading
import dev.laxa.mojimichi.ui.components.Panel
import dev.laxa.mojimichi.ui.components.SectionTitle
import dev.laxa.mojimichi.ui.components.Tag
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import dev.laxa.mojimichi.ui.theme.Studio
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

// ====================================================================== study tab: levels

data class LevelRow(val level: Int, val passedKanji: Int, val totalKanji: Int, val skip: LevelSkipRecord?)

data class StudyState(val current: Int, val levels: List<LevelRow>, val writingEnabled: Boolean)

class StudyViewModel(service: StudyService, study: StudyRepository, settings: SettingsRepository) : ViewModel() {
    val state = MutableStateFlow<StudyState?>(null)

    init {
        viewModelScope.launch {
            val path = service.path()
            combine(settings.settings, study.allCardsFlow()) { s, cards -> s to cards }.collectLatest { (s, cards) ->
                val passed = cards.filter { it.skill == Skill.Recognition && it.passed }.map { it.key }.toSet()
                val skips = study.levelSkips().associateBy { it.level }
                val progression = Progression(path)
                state.value = StudyState(
                    current = s.currentLevel,
                    levels = (1..path.levelCount).map { lv ->
                        val p = progression.levelProgress(lv, passed)
                        LevelRow(lv, p.passedKanji, p.totalKanji, skips[lv])
                    },
                    writingEnabled = s.writingEnabled,
                )
            }
        }
    }
}

@Composable
fun StudyScreen(
    onLevel: (Int) -> Unit,
    onPlacement: () -> Unit,
    onPractice: (String) -> Unit,
    onLeeches: () -> Unit,
    onWritingLessons: () -> Unit,
    vm: StudyViewModel = koinViewModel(),
) {
    val st by vm.state.collectAsState()
    val state = st ?: return Loading()
    val s = LocalStrings.current
    LazyColumn(Modifier.fillMaxSize().safeDrawingPadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(s.tabStudy, style = MaterialTheme.typography.headlineMedium)
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Panel(Modifier.weight(1f), onClick = onPlacement) {
                    Text(s.placementTest, style = MaterialTheme.typography.titleSmall)
                    Text(s.skipAheadBody, style = MaterialTheme.typography.bodySmall)
                }
                Panel(Modifier.weight(1f), onClick = { onPractice(dev.laxa.mojimichi.ui.navigation.Practice.MISTAKES) }) {
                    Text(s.extraStudy, style = MaterialTheme.typography.titleSmall)
                    Text(s.recentMistakes, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Panel(Modifier.weight(1f), onClick = onLeeches) {
                    Text(s.leechesTitle, style = MaterialTheme.typography.titleSmall)
                }
                if (state.writingEnabled) {
                    Panel(Modifier.weight(1f), onClick = onWritingLessons) {
                        Text(s.writingLessons, style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
            SectionTitle(s.levels)
        }
        items(state.levels, key = { it.level }) { row ->
            val isCurrent = row.level == state.current
            Panel(onClick = { onLevel(row.level) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.level(row.level), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    when {
                        row.skip?.status == "passed" -> Tag(s.levelSkipped)
                        row.skip?.status == "reopened" -> Tag(s.levelReopened)
                        isCurrent -> Tag(s.currentLevel, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
                        row.level > state.current -> Tag(s.levelLocked, MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                LinearProgressIndicator(
                    progress = { if (row.totalKanji == 0) 0f else row.passedKanji.toFloat() / row.totalKanji },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Text("${row.passedKanji} / ${row.totalKanji} ${s.itemTypePlural(ItemType.Kanji)}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

// ====================================================================== one level

data class LevelState(
    val level: Int,
    val items: List<Pair<PathItem, Card?>>,
    val availability: ExamAvailability,
    val current: Int,
)

class LevelViewModel(private val level: Int, private val service: StudyService, private val study: StudyRepository, settings: SettingsRepository) : ViewModel() {
    val state = MutableStateFlow<LevelState?>(null)

    init {
        viewModelScope.launch {
            val path = service.path()
            combine(settings.settings, study.allCardsFlow()) { s, cards -> s to cards }.collectLatest { (s, cards) ->
                val byKey = cards.filter { it.skill == Skill.Recognition }.associateBy { it.key }
                state.value = LevelState(
                    level = level,
                    items = path.level(level).map { it to byKey[it.key] },
                    availability = service.examAvailability(level),
                    current = s.currentLevel,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LevelScreen(level: Int, onBack: () -> Unit, onOpen: (ItemKey) -> Unit, onExam: (Int) -> Unit, onPractice: (Int) -> Unit, vm: LevelViewModel = koinViewModel { parametersOf(level) }) {
    val st by vm.state.collectAsState()
    val s = LocalStrings.current
    Scaffold(topBar = { BackTopBar(s.level(level), onBack) }) { pad ->
        val state = st ?: return@Scaffold Loading(Modifier.padding(pad))
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            if (level >= state.current && state.availability != ExamAvailability.AlreadyPassed) {
                Panel(onClick = { onExam(level) }) {
                    Text(s.levelExam, style = MaterialTheme.typography.titleMedium)
                    Text(s.skipAheadBody, style = MaterialTheme.typography.bodyMedium)
                }
            }
            OutlinedButton(onClick = { onPractice(level) }, modifier = Modifier.padding(top = 8.dp)) { Text(s.extraStudy) }
            ItemType.entries.forEach { type ->
                val list = state.items.filter { it.first.type == type && !it.first.extraTrack }
                if (list.isEmpty()) return@forEach
                SectionTitle(s.itemTypePlural(type))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    list.forEach { (item, card) ->
                        ItemTile(
                            text = card?.cachedText?.takeIf { type != ItemType.Component } ?: displayFor(item.key),
                            type = type,
                            size = 48.dp,
                            stage = card?.stage?.takeIf { card.state != CardState.Lesson },
                            locked = card == null,
                            onClick = { onOpen(item.key) },
                        )
                    }
                }
            }
        }
    }
}

private val componentGlyphs = mapOf(
    "化" to "亻", "个" to "个", "并" to "丷", "刈" to "刂", "込" to "辶", "尚" to "⺌", "忙" to "忄", "扎" to "扌", "汁" to "氵",
    "犯" to "犭", "艾" to "艹", "邦" to "阝", "阡" to "阝", "老" to "⺹", "杰" to "灬", "礼" to "礻", "疔" to "疒", "禹" to "禸",
    "初" to "衤", "買" to "罒", "滴" to "啇",
)

/** Display text for a path item without a database lookup. */
fun displayFor(key: ItemKey): String = if (key.type == ItemType.Component) componentGlyphs[key.text] ?: key.text else key.text

// ====================================================================== difficult items

class LeechesViewModel(study: StudyRepository, dict: DictionaryRepository) : ViewModel() {
    val leeches = MutableStateFlow<List<Pair<Card, List<KanjiInfo>>>?>(null)

    init {
        viewModelScope.launch {
            leeches.value = study.leeches().map { c ->
                val look = if (c.type == ItemType.Kanji) dict.kanji(c.key.text)?.lookalikes.orEmpty() else emptyList()
                c to dict.kanjiMany(look)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LeechesScreen(onBack: () -> Unit, onOpen: (ItemKey) -> Unit, onPractice: () -> Unit, vm: LeechesViewModel = koinViewModel()) {
    val list by vm.leeches.collectAsState()
    val s = LocalStrings.current
    Scaffold(topBar = { BackTopBar(s.leechesTitle, onBack) }) { pad ->
        val items = list ?: return@Scaffold Loading(Modifier.padding(pad))
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(s.leechesBody, style = MaterialTheme.typography.bodyMedium)
            if (items.isEmpty()) {
                EmptyState(s.noResults)
            } else {
                Button(onClick = onPractice) { Text(s.extraStudy) }
            }
            items.forEach { (card, look) ->
                Panel(onClick = { onOpen(card.key) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ItemTile(card.cachedText, card.type, size = 48.dp, onClick = { onOpen(card.key) })
                        Text("  ${card.lapses}×", style = MaterialTheme.typography.titleMedium)
                    }
                    if (look.isNotEmpty()) {
                        Text(s.lookalikes, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            look.forEach { k ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    ItemTile(k.literal, ItemType.Kanji, size = 40.dp, onClick = { onOpen(k.key) })
                                    Text(k.meanings.firstOrNull().orEmpty(), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ====================================================================== statistics

data class StatsState(
    val totalReviews: Long,
    val accuracy: Int,
    val days: List<Pair<Long, Long>>,
    val joyo: List<Pair<String, Stage?>>,
    val stageCounts: Map<Stage, Int>,
)

class StatsViewModel(study: StudyRepository, dict: DictionaryRepository, clock: AppClock) : ViewModel() {
    val state = MutableStateFlow<StatsState?>(null)

    init {
        viewModelScope.launch {
            val now = clock.now()
            val from = clock.dayStart(now) - 83 * DAY_MS
            val offset = clock.dayOffset()
            val counts = study.dailyCounts(from, offset).associate { it.first to (it.second to it.third) }
            val firstDay = (from - offset) / DAY_MS
            val days = (0 until 84).map { i -> counts[firstDay + i]?.let { it.first to it.second } ?: (0L to 0L) }
            val total = days.sumOf { it.first }
            val correct = days.sumOf { it.second }
            val cards = study.allCards().filter { it.skill == Skill.Recognition }.associateBy { it.key }
            val joyo = dict.kanjiByFilter("joyo", null, null, null, 2200).sortedWith(compareBy({ it.grade ?: 9 }, { it.freqRank ?: 9999 }))
                .map { k -> k.literal to cards[k.key]?.let { c -> if (c.state == CardState.Lesson) null else c.stage } }
            state.value = StatsState(
                totalReviews = study.reviewCount(),
                accuracy = if (total == 0L) 0 else (correct * 100 / total).toInt(),
                days = days,
                joyo = joyo,
                stageCounts = cards.values.groupingBy { it.stage }.eachCount(),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatsScreen(onBack: () -> Unit, onOpen: (ItemKey) -> Unit, vm: StatsViewModel = koinViewModel()) {
    val st by vm.state.collectAsState()
    val s = LocalStrings.current
    val colors = Studio.colors
    Scaffold(topBar = { BackTopBar(s.statsTitle, onBack) }) { pad ->
        val state = st ?: return@Scaffold Loading(Modifier.padding(pad))
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                BigNumber("${state.totalReviews}", s.totalReviews)
                BigNumber("${state.accuracy}%", s.correct)
            }
            SectionTitle(s.reviewsPerDay)
            val max = (state.days.maxOfOrNull { it.first } ?: 1L).coerceAtLeast(1L)
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                state.days.chunked(7).forEach { week ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        week.forEach { (n, _) ->
                            val alpha = if (n == 0L) 0.08f else 0.25f + 0.75f * n / max
                            Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = alpha)))
                        }
                    }
                }
            }
            SectionTitle(s.joyoGrid)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                state.joyo.forEach { (k, stage) ->
                    Box(
                        Modifier.size(22.dp).clip(RoundedCornerShape(3.dp))
                            .background(stage?.let { colors.stages.getValue(it) } ?: colors.locked)
                            .clickable { onOpen(ItemKey.kanji(k)) },
                        contentAlignment = Alignment.Center,
                    ) {
                        JText(k, fontSize = androidx.compose.ui.unit.TextUnit(12f, androidx.compose.ui.unit.TextUnitType.Sp), color = if (stage == null) MaterialTheme.colorScheme.onSurfaceVariant else colors.onItem)
                    }
                }
            }
            Box(Modifier.height(24.dp))
        }
    }
}
