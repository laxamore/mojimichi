package dev.laxa.mojimichi.ui.screens.dictionary

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.laxa.mojimichi.core.deinflect.Conjugator
import dev.laxa.mojimichi.core.kana.Kana
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.ItemType
import dev.laxa.mojimichi.core.model.Lang
import dev.laxa.mojimichi.core.srs.Card
import dev.laxa.mojimichi.core.srs.CardState
import dev.laxa.mojimichi.core.stroke.ReferenceStroke
import dev.laxa.mojimichi.data.dict.ComponentInfo
import dev.laxa.mojimichi.data.dict.DictionaryRepository
import dev.laxa.mojimichi.data.dict.ExampleSentence
import dev.laxa.mojimichi.data.dict.FuriganaSegment
import dev.laxa.mojimichi.data.dict.KanjiInfo
import dev.laxa.mojimichi.data.dict.KanjiWord
import dev.laxa.mojimichi.data.dict.WordDetail
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.data.user.StudyRepository
import dev.laxa.mojimichi.data.user.WordList
import dev.laxa.mojimichi.platform.SpeechService
import dev.laxa.mojimichi.study.AppClock
import dev.laxa.mojimichi.study.StudyService
import dev.laxa.mojimichi.ui.components.BackTopBar
import dev.laxa.mojimichi.ui.components.FuriganaText
import dev.laxa.mojimichi.ui.components.ItemTile
import dev.laxa.mojimichi.ui.components.JText
import dev.laxa.mojimichi.ui.components.Loading
import dev.laxa.mojimichi.ui.components.Panel
import dev.laxa.mojimichi.ui.components.PitchAccent
import dev.laxa.mojimichi.ui.components.ReadingLine
import dev.laxa.mojimichi.ui.components.ReportButton
import dev.laxa.mojimichi.ui.components.ReportSubject
import dev.laxa.mojimichi.ui.components.SectionTitle
import dev.laxa.mojimichi.ui.components.StageTag
import dev.laxa.mojimichi.ui.components.StrokeOrderAnimation
import dev.laxa.mojimichi.ui.components.Tag
import dev.laxa.mojimichi.ui.components.TagRow
import dev.laxa.mojimichi.ui.components.TranslatedTag
import dev.laxa.mojimichi.ui.components.relativeTime
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import dev.laxa.mojimichi.ui.screens.study.currentLang
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** The learner's own data for an item: progress, notes, synonyms, lists. */
data class Personal(
    val card: Card?,
    val note: String,
    val synonyms: List<String>,
    val lists: List<WordList>,
    val inLists: Set<Long>,
)

/** Shared actions of every dictionary entry page. */
abstract class EntryViewModel(
    protected val key: ItemKey,
    protected val service: StudyService,
    protected val study: StudyRepository,
    protected val settings: SettingsRepository,
    protected val clock: AppClock,
) : ViewModel() {
    val personal = MutableStateFlow<Personal?>(null)

    protected fun loadPersonal() = viewModelScope.launch {
        val lang = settings.current().meaningLang
        personal.value = Personal(
            card = study.card(key),
            note = study.note(key).orEmpty(),
            synonyms = study.synonyms(key, lang),
            lists = study.lists().first(),
            inLists = study.listsContaining(key),
        )
    }

    fun addToStudy() = viewModelScope.launch { service.addToStudy(key); loadPersonal() }
    fun setSuspended(value: Boolean) = viewModelScope.launch { service.suspend(key, value); loadPersonal() }
    fun saveNote(text: String) = viewModelScope.launch { study.putNote(key, text, clock.now()); loadPersonal() }
    fun addSynonym(text: String) = viewModelScope.launch { if (text.isNotBlank()) study.addSynonym(key, settings.current().meaningLang, text); loadPersonal() }
    fun removeSynonym(text: String) = viewModelScope.launch { study.removeSynonym(key, settings.current().meaningLang, text); loadPersonal() }
    fun toggleList(id: Long, add: Boolean) = viewModelScope.launch {
        if (add) study.addToList(id, key, clock.now()) else study.removeFromList(id, key)
        loadPersonal()
    }
    fun createList(name: String) = viewModelScope.launch {
        if (name.isBlank()) return@launch
        val id = study.createList(name, clock.now())
        study.addToList(id, key, clock.now())
        loadPersonal()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonalSection(vm: EntryViewModel, onCheck: () -> Unit, showLists: Boolean) {
    val p by vm.personal.collectAsState()
    val personal = p ?: return
    val s = LocalStrings.current
    val clock = koinInject<AppClock>()
    var listDialog by remember { mutableStateOf(false) }
    var synonym by remember { mutableStateOf("") }
    var note by remember(personal.note) { mutableStateOf(personal.note) }

    SectionTitle(s.studyStatus)
    Panel {
        val card = personal.card
        when {
            card == null -> {
                Text(s.notStudied, style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Button(onClick = { vm.addToStudy() }) { Text(s.addToStudy) }
                    OutlinedButton(onClick = onCheck) { Text(s.iKnowThis) }
                }
            }
            card.state == CardState.Lesson || card.state == CardState.Verify -> {
                Text(s.waitingForLesson, style = MaterialTheme.typography.bodyLarge)
                OutlinedButton(onClick = onCheck, modifier = Modifier.padding(top = 8.dp)) { Text(s.iKnowThis) }
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StageTag(card.stage)
                    card.due?.takeIf { card.state != CardState.Suspended }?.let {
                        Text("  " + s.nextReview(relativeTime(it, clock.now(), s)), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                TextButton(onClick = { vm.setSuspended(card.state != CardState.Suspended) }) {
                    Text(if (card.state == CardState.Suspended) s.unsuspend else s.suspend)
                }
            }
        }
    }

    SectionTitle(s.synonyms)
    TagRow {
        personal.synonyms.forEach { syn -> InputChip(selected = false, onClick = { vm.removeSynonym(syn) }, label = { Text("$syn  ×") }) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(synonym, { synonym = it }, Modifier.weight(1f), placeholder = { Text(s.addSynonym) }, singleLine = true)
        TextButton(onClick = { vm.addSynonym(synonym); synonym = "" }) { Text(s.add) }
    }

    SectionTitle(s.notes)
    OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), placeholder = { Text(s.notesHint) }, minLines = 2)
    if (note != personal.note) TextButton(onClick = { vm.saveNote(note) }) { Text(s.save) }

    if (showLists) {
        OutlinedButton(onClick = { listDialog = true }, modifier = Modifier.padding(top = 12.dp)) {
            Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, null)
            Text("  ${s.addToList}")
        }
    }
    if (listDialog) {
        var newName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { listDialog = false },
            title = { Text(s.addToList) },
            text = {
                Column {
                    personal.lists.forEach { l ->
                        Row(Modifier.fillMaxWidth().clickable { vm.toggleList(l.id, l.id !in personal.inLists) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(l.id in personal.inLists, { vm.toggleList(l.id, it) })
                            Text(l.name)
                        }
                    }
                    OutlinedTextField(newName, { newName = it }, Modifier.fillMaxWidth(), placeholder = { Text(s.newList) }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = { vm.createList(newName); newName = ""; listDialog = false }) { Text(s.done) } },
        )
    }
}

// ====================================================================== kanji page

data class KanjiPage(
    val info: KanjiInfo,
    val components: List<ComponentInfo>,
    val strokes: List<ReferenceStroke>,
    val words: List<KanjiWord>,
    val lookalikes: List<KanjiInfo>,
)

class KanjiViewModel(
    literal: String,
    private val dict: DictionaryRepository,
    service: StudyService,
    study: StudyRepository,
    settings: SettingsRepository,
    clock: AppClock,
) : EntryViewModel(ItemKey.kanji(literal), service, study, settings, clock) {
    val page = MutableStateFlow<KanjiPage?>(null)

    init {
        viewModelScope.launch {
            val info = dict.kanji(literal) ?: return@launch
            page.value = KanjiPage(
                info = info,
                components = dict.componentsOf(literal),
                strokes = dict.strokes(literal).map { ReferenceStroke.parse(it.index, it.type, it.path) },
                words = dict.wordsForKanji(literal, 40, settings.current().meaningLang),
                lookalikes = dict.kanjiMany(info.lookalikes),
            )
        }
        loadPersonal()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KanjiScreen(
    literal: String,
    onBack: () -> Unit,
    onOpen: (ItemKey) -> Unit,
    onPractice: (String) -> Unit,
    onCheck: (ItemKey) -> Unit,
    vm: KanjiViewModel = koinViewModel(key = "kanji-$literal") { parametersOf(literal) },
) {
    val pg by vm.page.collectAsState()
    val s = LocalStrings.current
    val lang = currentLang()
    val speech = koinInject<SpeechService>()
    Scaffold(topBar = { BackTopBar(literal, onBack) { ReportButton(ReportSubject(literal, "k:$literal")) } }) { pad ->
        val page = pg ?: return@Scaffold Loading(Modifier.padding(pad))
        val k = page.info
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ItemTile(k.literal, ItemType.Kanji, size = 104.dp)
                Column(Modifier.padding(start = 16.dp).weight(1f)) {
                    Text(k.meaningsIn(lang).joinToString(", "), style = MaterialTheme.typography.titleLarge)
                    if (lang == Lang.Indonesian && k.meaningsId.isNullOrEmpty()) Tag(s.language(Lang.English))
                    TagRow {
                        Tag(s.strokes(k.strokes))
                        Tag(when (k.kanjiSet) { "joyo" -> s.joyo; "jinmeiyo" -> s.jinmeiyo; else -> s.otherKanji })
                        k.grade?.let { Tag(s.grade(it)) }
                        k.jlpt?.let { Tag(s.jlpt(it)) }
                        k.freqRank?.let { Tag(s.frequency(it)) }
                    }
                }
            }
            SectionTitle(s.reading)
            k.primaryReading?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${s.primaryReading}: ", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    JText(it, style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = { speech.speak(it) }) { Icon(Icons.AutoMirrored.Outlined.VolumeUp, s.speak) }
                }
            }
            ReadingLine(s.onyomi, k.onReadings)
            ReadingLine(s.kunyomi, k.kunReadings)
            ReadingLine(s.nanori, k.nanori)

            SectionTitle(s.strokeOrder)
            if (page.strokes.isEmpty()) {
                Text(s.noStrokeData)
            } else {
                StrokeOrderAnimation(page.strokes, Modifier.widthIn(max = 240.dp))
                OutlinedButton(onClick = { onPractice(k.literal) }, modifier = Modifier.padding(top = 8.dp)) { Text(s.practiceWriting) }
            }

            if (page.components.isNotEmpty()) {
                SectionTitle(s.componentsTitle)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    page.components.forEach { c ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ItemTile(c.glyph, ItemType.Component, size = 44.dp, onClick = { onOpen(c.key) })
                            Text(c.name(lang), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            if (page.words.isNotEmpty()) {
                SectionTitle(s.wordsByReading)
                page.words.groupBy { it.reading }.forEach { (reading, words) ->
                    JText(reading, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
                    words.forEach { w ->
                        Row(Modifier.fillMaxWidth().clickable { onOpen(ItemKey.word(w.summary.entSeq, w.form)) }.padding(vertical = 6.dp)) {
                            JText(w.form, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.widthIn(min = 72.dp))
                            Column(Modifier.padding(start = 12.dp)) {
                                JText(w.summary.reading, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(w.summary.glosses.take(3).joinToString("; "), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                            }
                        }
                    }
                }
            }

            if (page.lookalikes.isNotEmpty()) {
                SectionTitle(s.lookalikes)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    page.lookalikes.forEach { l ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ItemTile(l.literal, ItemType.Kanji, size = 44.dp, onClick = { onOpen(l.key) })
                            Text(l.meaningsIn(lang).firstOrNull().orEmpty(), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            PersonalSection(vm, onCheck = { onCheck(ItemKey.kanji(k.literal)) }, showLists = true)
            Box(Modifier.height(32.dp))
        }
    }
}

// ====================================================================== word page

data class WordPage(
    val detail: WordDetail,
    val form: String,
    val reading: String,
    val pitch: String?,
    val furigana: List<FuriganaSegment>?,
    val sentences: List<ExampleSentence>,
    val kanji: List<KanjiInfo>,
)

class WordViewModel(
    entSeq: Long,
    form: String,
    private val dict: DictionaryRepository,
    service: StudyService,
    study: StudyRepository,
    settings: SettingsRepository,
    clock: AppClock,
) : EntryViewModel(ItemKey.word(entSeq, form), service, study, settings, clock) {
    val page = MutableStateFlow<WordPage?>(null)

    init {
        viewModelScope.launch {
            val d = dict.word(entSeq) ?: return@launch
            val isForm = d.forms.any { it.text == form }
            val readings = d.readingsFor(if (isForm) form else null)
            val reading = readings.firstOrNull { r -> r.tags.none { it in setOf("ok", "ik", "rk", "sk") } } ?: readings.firstOrNull() ?: d.readings.first()
            page.value = WordPage(
                detail = d,
                form = form,
                reading = reading.text,
                pitch = reading.pitch,
                furigana = if (isForm) dict.furigana(entSeq, form, reading.text) else null,
                sentences = dict.sentences(entSeq, 8),
                kanji = dict.kanjiMany(Kana.kanjiIn(form)),
            )
        }
        loadPersonal()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WordScreen(
    entSeq: Long,
    form: String,
    onBack: () -> Unit,
    onOpen: (ItemKey) -> Unit,
    onCheck: (ItemKey) -> Unit,
    vm: WordViewModel = koinViewModel(key = "word-$entSeq-$form") { parametersOf(entSeq, form) },
) {
    val pg by vm.page.collectAsState()
    val s = LocalStrings.current
    val lang = currentLang()
    val speech = koinInject<SpeechService>()
    var showConjugation by remember { mutableStateOf(false) }
    Scaffold(topBar = { BackTopBar(form, onBack) { ReportButton(ReportSubject(form, "w:$entSeq:$form")) } }) { pad ->
        val page = pg ?: return@Scaffold Loading(Modifier.padding(pad))
        val d = page.detail
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                if (page.furigana != null) FuriganaText(page.furigana, fontSize = 44.sp) else JText(page.form, fontSize = 44.sp)
                Box(Modifier.weight(1f))
                IconButton(onClick = { speech.speak(Kana.toHiragana(page.reading)) }) { Icon(Icons.AutoMirrored.Outlined.VolumeUp, s.speak) }
            }
            TagRow {
                if (d.common) Tag(s.commonWord)
                d.jlpt?.let { Tag(s.jlpt(it)) }
            }
            if (page.pitch != null) {
                SectionTitle(s.pitchAccent)
                PitchAccent(page.reading, page.pitch)
            }

            SectionTitle(s.senses)
            d.senses.filter { sense -> "*" in sense.appliesToForms || page.form in sense.appliesToForms || d.forms.none { it.text == page.form } }
                .forEachIndexed { i, sense ->
                    Column(Modifier.padding(vertical = 6.dp)) {
                        if (sense.pos.isNotEmpty()) Text(sense.pos.joinToString(" · ") { s.pos(it) }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Row {
                            Text("${i + 1}. ", style = MaterialTheme.typography.bodyLarge)
                            Text(sense.glossesIn(lang).joinToString("; "), style = MaterialTheme.typography.bodyLarge)
                        }
                        if (lang == Lang.Indonesian && !sense.translated.isNullOrEmpty() && !sense.translationVerified) {
                            var showEnglish by remember(i) { mutableStateOf(false) }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TranslatedTag(showEnglish) { showEnglish = !showEnglish }
                                if (showEnglish) Text("  " + sense.glosses.joinToString("; "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        val notes = sense.misc + sense.field + sense.dialect + sense.info
                        if (notes.isNotEmpty()) Text(notes.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

            val conj = Conjugator.conjugate(page.form, d.allPos)
            if (conj.isNotEmpty()) {
                TextButton(onClick = { showConjugation = !showConjugation }) { Text(s.conjugation) }
                if (showConjugation) {
                    Panel {
                        Row { Text("", Modifier.weight(1f)); Text(s.plain, Modifier.weight(1.3f), style = MaterialTheme.typography.labelLarge); Text(s.polite, Modifier.weight(1.3f), style = MaterialTheme.typography.labelLarge) }
                        conj.forEach { c ->
                            HorizontalDivider()
                            Row(Modifier.padding(vertical = 6.dp)) {
                                Text(s.formLabel(c.label), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                                JText(c.plain, Modifier.weight(1.3f))
                                JText(c.polite ?: "—", Modifier.weight(1.3f))
                            }
                        }
                    }
                }
            }

            val others = d.forms.map { it.text }.filter { it != page.form } + d.readings.map { it.text }.filter { it != page.reading }
            if (others.isNotEmpty()) {
                SectionTitle(s.otherForms)
                JText(others.joinToString("、"))
            }

            if (page.kanji.isNotEmpty()) {
                SectionTitle(s.kanjiInWord)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    page.kanji.forEach { k -> KanjiChip(k, onOpen) }
                }
            }

            if (page.sentences.isNotEmpty()) {
                SectionTitle(s.exampleSentences)
                page.sentences.forEach { sentence ->
                    Panel(Modifier.padding(bottom = 8.dp)) {
                        JText(sentence.japanese)
                        Text(
                            if (lang == Lang.Indonesian) sentence.indonesian ?: sentence.english else sentence.english,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            PersonalSection(vm, onCheck = { onCheck(ItemKey.word(entSeq, page.form)) }, showLists = true)
            Box(Modifier.height(32.dp))
        }
    }
}

// ====================================================================== component page

class ComponentViewModel(
    id: String,
    private val dict: DictionaryRepository,
    service: StudyService,
    study: StudyRepository,
    settings: SettingsRepository,
    clock: AppClock,
) : EntryViewModel(ItemKey.component(id), service, study, settings, clock) {
    val info = MutableStateFlow<Pair<ComponentInfo, List<KanjiInfo>>?>(null)

    init {
        viewModelScope.launch {
            val c = dict.component(id) ?: return@launch
            info.value = c to dict.kanjiUsingComponent(id)
        }
        loadPersonal()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ComponentScreen(id: String, onBack: () -> Unit, onOpen: (ItemKey) -> Unit, onCheck: (ItemKey) -> Unit, vm: ComponentViewModel = koinViewModel(key = "component-$id") { parametersOf(id) }) {
    val data by vm.info.collectAsState()
    val s = LocalStrings.current
    val lang = currentLang()
    Scaffold(topBar = {
        BackTopBar(s.itemType(ItemType.Component), onBack) { data?.let { (c, _) -> ReportButton(ReportSubject(c.glyph, "c:$id")) } }
    }) { pad ->
        val (c, kanji) = data ?: return@Scaffold Loading(Modifier.padding(pad))
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ItemTile(c.glyph, ItemType.Component, size = 104.dp)
                Column(Modifier.padding(start = 16.dp)) {
                    Text(c.name(lang), style = MaterialTheme.typography.headlineSmall)
                    Text(s.strokes(c.strokes), style = MaterialTheme.typography.bodyMedium)
                }
            }
            SectionTitle(s.usedInKanji)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                kanji.forEach { k -> ItemTile(k.literal, ItemType.Kanji, size = 44.dp, onClick = { onOpen(k.key) }) }
            }
            PersonalSection(vm, onCheck = { onCheck(ItemKey.component(id)) }, showLists = false)
        }
    }
}
