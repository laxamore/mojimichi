package dev.laxa.mojimichi.ui.screens.dictionary

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.ItemType
import dev.laxa.mojimichi.data.dict.ComponentInfo
import dev.laxa.mojimichi.data.dict.DictionaryRepository
import dev.laxa.mojimichi.data.dict.KanjiInfo
import dev.laxa.mojimichi.data.dict.SearchResults
import dev.laxa.mojimichi.data.dict.WordHit
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.data.user.StudyRepository
import dev.laxa.mojimichi.platform.CameraTextCapture
import dev.laxa.mojimichi.platform.ExternalLookup
import dev.laxa.mojimichi.platform.HandwritingRecognizer
import dev.laxa.mojimichi.platform.InkPoint
import dev.laxa.mojimichi.study.AppClock
import dev.laxa.mojimichi.ui.components.DrawingPad
import dev.laxa.mojimichi.ui.components.EmptyState
import dev.laxa.mojimichi.ui.components.ItemTile
import dev.laxa.mojimichi.ui.components.JText
import dev.laxa.mojimichi.ui.components.SectionTitle
import dev.laxa.mojimichi.ui.components.Tag
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import dev.laxa.mojimichi.ui.theme.Studio
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

enum class SearchMode { Text, Radicals, Draw, Camera }

class DictionaryViewModel(
    private val dict: DictionaryRepository,
    private val study: StudyRepository,
    private val settings: SettingsRepository,
    private val ink: HandwritingRecognizer,
    private val clock: AppClock,
    lookup: ExternalLookup,
) : ViewModel() {
    val query = MutableStateFlow("")
    val results = MutableStateFlow<SearchResults?>(null)
    val recent = MutableStateFlow<List<String>>(emptyList())
    val mode = MutableStateFlow(SearchMode.Text)
    val components = MutableStateFlow<List<ComponentInfo>>(emptyList())
    val selected = MutableStateFlow<List<String>>(emptyList())
    val radicalResults = MutableStateFlow<Pair<List<KanjiInfo>, Set<String>>>(emptyList<KanjiInfo>() to emptySet())
    val inkStrokes = MutableStateFlow<List<List<Pair<Offset, Long>>>>(emptyList())
    val candidates = MutableStateFlow<List<String>>(emptyList())
    val inkReady = ink.modelReady
    val cameraLines = MutableStateFlow<List<String>>(emptyList())
    private var inkJob: Job? = null

    init {
        viewModelScope.launch { recent.value = study.recentSearches() }
        observeQuery()
        viewModelScope.launch {
            lookup.pending.collect { text ->
                if (text != null) {
                    mode.value = SearchMode.Text
                    query.value = text
                    lookup.pending.value = null
                }
            }
        }
    }

    @OptIn(FlowPreview::class)
    private fun observeQuery() = viewModelScope.launch {
        query.debounce(200).distinctUntilChanged().collectLatest { q ->
            if (q.isBlank()) {
                results.value = null
            } else {
                results.value = dict.search(q, settings.current().meaningLang)
            }
        }
    }

    fun commitSearch() = viewModelScope.launch {
        val q = query.value.trim()
        if (q.isNotEmpty()) {
            study.addSearch(q, clock.now())
            recent.value = study.recentSearches()
        }
    }

    fun clearHistory() = viewModelScope.launch {
        study.clearSearches()
        recent.value = emptyList()
    }

    fun setMode(m: SearchMode) {
        mode.value = m
        if (m == SearchMode.Radicals && components.value.isEmpty()) viewModelScope.launch { components.value = dict.allComponents() }
    }

    fun toggleComponent(id: String) = viewModelScope.launch {
        val now = selected.value.toMutableList().apply { if (id in this) remove(id) else add(id) }
        selected.value = now
        radicalResults.value = dict.radicalSearch(now)
    }

    fun addStroke(points: List<Offset>, width: Float) {
        val t = clock.now()
        inkStrokes.value = inkStrokes.value + listOf(points.mapIndexed { i, p -> p to t + i * 10L })
        recognize(width)
    }

    fun clearInk() {
        inkStrokes.value = emptyList()
        candidates.value = emptyList()
    }

    fun undoStroke(width: Float) {
        inkStrokes.value = inkStrokes.value.dropLast(1)
        recognize(width)
    }

    private fun recognize(width: Float) {
        inkJob?.cancel()
        inkJob = viewModelScope.launch {
            candidates.value = if (inkStrokes.value.isEmpty()) emptyList() else {
                ink.recognize(inkStrokes.value.map { s -> s.map { (p, t) -> InkPoint(p.x, p.y, t) } }, width, width / 1.4f)
            }
        }
    }

    fun downloadInk() = viewModelScope.launch { ink.downloadModel() }

    fun appendToQuery(text: String) {
        query.value += text
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DictionaryScreen(onOpen: (ItemKey) -> Unit, vm: DictionaryViewModel = koinViewModel()) {
    val s = LocalStrings.current
    val query by vm.query.collectAsState()
    val mode by vm.mode.collectAsState()
    val camera = koinInject<CameraTextCapture>()

    if (mode == SearchMode.Camera) {
        camera.Content(onLines = { vm.cameraLines.value = it; vm.setMode(SearchMode.Text) }, onClose = { vm.setMode(SearchMode.Text) })
        return
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        OutlinedTextField(
            value = query,
            onValueChange = { vm.query.value = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text(s.searchHint) },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { vm.query.value = "" }) { Icon(Icons.Filled.Clear, s.clear) } },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(localeList = dev.laxa.mojimichi.ui.theme.JapaneseLocale),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { vm.commitSearch() }),
            shape = RoundedCornerShape(28.dp),
        )
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ModeChip(s.radicals, Icons.Outlined.GridView, mode == SearchMode.Radicals) { vm.setMode(if (mode == SearchMode.Radicals) SearchMode.Text else SearchMode.Radicals) }
            ModeChip(s.handwriting, Icons.Outlined.Draw, mode == SearchMode.Draw) { vm.setMode(if (mode == SearchMode.Draw) SearchMode.Text else SearchMode.Draw) }
            if (camera.supported) ModeChip(s.camera, Icons.Outlined.CameraAlt, false) { vm.setMode(SearchMode.Camera) }
        }
        when (mode) {
            SearchMode.Radicals -> RadicalPanel(vm, onOpen)
            SearchMode.Draw -> DrawPanel(vm)
            else -> Unit
        }
        if (mode != SearchMode.Radicals) Results(vm, onOpen)
    }
}

@Composable
private fun ModeChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) }, leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Results(vm: DictionaryViewModel, onOpen: (ItemKey) -> Unit) {
    val s = LocalStrings.current
    val results by vm.results.collectAsState()
    val recent by vm.recent.collectAsState()
    val cameraLines by vm.cameraLines.collectAsState()
    val r = results
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        if (cameraLines.isNotEmpty() && r == null) {
            item { SectionTitle(s.tapToSearch) }
            items(cameraLines) { line ->
                JText(line, Modifier.fillMaxWidth().clickable { vm.query.value = line }.padding(vertical = 10.dp), style = MaterialTheme.typography.titleMedium)
                HorizontalDivider()
            }
        }
        if (r == null) {
            if (recent.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle(s.recent, Modifier.weight(1f))
                        TextButton(onClick = { vm.clearHistory() }) { Text(s.clearHistory) }
                    }
                }
                items(recent) { q ->
                    Row(Modifier.fillMaxWidth().clickable { vm.query.value = q }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.History, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        JText(q, Modifier.padding(start = 12.dp))
                    }
                }
            }
            return@LazyColumn
        }
        if (r.isEmpty) item { EmptyState(s.noResults) }
        r.converted?.let { item { Text(s.romajiAs(it), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        if (r.kanji.isNotEmpty()) {
            item {
                SectionTitle(s.kanjiSection)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    r.kanji.forEach { k -> KanjiChip(k, onOpen) }
                }
            }
        }
        if (r.words.isNotEmpty()) {
            item { SectionTitle(s.wordsSection) }
            items(r.words, key = { it.summary.entSeq }) { hit -> WordRow(hit, onOpen) }
        }
    }
}

@Composable
fun KanjiChip(k: KanjiInfo, onOpen: (ItemKey) -> Unit) {
    val lang = dev.laxa.mojimichi.ui.screens.study.currentLang()
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { onOpen(k.key) }) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ItemTile(k.literal, ItemType.Kanji, size = 40.dp)
            Column(Modifier.padding(start = 8.dp)) {
                Text(k.meaningsIn(lang).take(2).joinToString(", "), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                k.primaryReading?.let { JText(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
fun WordRow(hit: WordHit, onOpen: (ItemKey) -> Unit) {
    val s = LocalStrings.current
    val w = hit.summary
    Column(Modifier.fillMaxWidth().clickable { onOpen(w.key) }.padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            JText(w.display, style = MaterialTheme.typography.titleLarge)
            if (w.form != null) JText("  ${w.reading}", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.weight(1f))
            if (w.common) Tag(s.commonWord)
            w.jlpt?.let { Box(Modifier.padding(start = 4.dp)) { Tag(s.jlpt(it), MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer) } }
        }
        Text(w.glosses.take(4).joinToString("; "), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
        if (hit.via != null) {
            Text(s.deinflected(hit.via, hit.inflections.joinToString(", ") { s.inflection(it) }), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
    HorizontalDivider()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RadicalPanel(vm: DictionaryViewModel, onOpen: (ItemKey) -> Unit) {
    val s = LocalStrings.current
    val components by vm.components.collectAsState()
    val selected by vm.selected.collectAsState()
    val res by vm.radicalResults.collectAsState()
    val colors = Studio.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        if (selected.isNotEmpty()) {
            Text(s.resultCount(res.first.size), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                res.first.take(120).forEach { k -> ItemTile(k.literal, ItemType.Kanji, size = 40.dp, onClick = { onOpen(k.key) }) }
            }
            HorizontalDivider()
        }
        Text(s.selectComponents, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(vertical = 8.dp))
        components.groupBy { it.strokes }.toSortedMap().forEach { (strokes, list) ->
            Text("$strokes", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                list.forEach { c ->
                    val isSelected = c.id in selected
                    val possible = selected.isEmpty() || isSelected || c.id in res.second
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = when {
                            isSelected -> colors.component
                            possible -> MaterialTheme.colorScheme.surfaceContainerHigh
                            else -> MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).clickable(enabled = possible) { vm.toggleComponent(c.id) },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            JText(
                                c.glyph,
                                fontSize = 20.sp,
                                color = when {
                                    isSelected -> colors.onItem
                                    possible -> MaterialTheme.colorScheme.onSurface
                                    else -> MaterialTheme.colorScheme.outlineVariant
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawPanel(vm: DictionaryViewModel) {
    val s = LocalStrings.current
    val strokes by vm.inkStrokes.collectAsState()
    val candidates by vm.candidates.collectAsState()
    val ready by vm.inkReady.collectAsState()
    var width by remember { mutableFloatStateOf(1f) }
    Column(Modifier.padding(16.dp)) {
        if (!ready) {
            Text(s.inkModelBody, style = MaterialTheme.typography.bodyMedium)
            Button(onClick = { vm.downloadInk() }, modifier = Modifier.padding(vertical = 8.dp)) { Text(s.downloadInkModel) }
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                candidates.take(12).forEach { c ->
                    OutlinedButton(onClick = { vm.appendToQuery(c); vm.clearInk() }) { JText(c, fontSize = 22.sp) }
                }
            }
            DrawingPad(
                strokes = strokes.map { st -> st.map { it.first } },
                onStrokesChange = { all -> vm.addStroke(all.last(), width) },
                onSize = { width = it },
                modifier = Modifier.padding(vertical = 8.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.undoStroke(width) }) { Text(s.undo) }
                OutlinedButton(onClick = { vm.clearInk() }) { Text(s.clear) }
            }
        }
    }
}
