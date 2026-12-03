package dev.laxa.mojimichi.ui.screens.study

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.ItemType
import dev.laxa.mojimichi.study.Mnemonic
import dev.laxa.mojimichi.study.StudyItem
import dev.laxa.mojimichi.ui.components.ReadingTypeBadge
import dev.laxa.mojimichi.ui.components.ItemTile
import dev.laxa.mojimichi.ui.components.JText
import dev.laxa.mojimichi.ui.components.Panel
import dev.laxa.mojimichi.ui.components.PitchAccent
import dev.laxa.mojimichi.ui.components.SectionTitle
import dev.laxa.mojimichi.ui.components.Tag
import dev.laxa.mojimichi.ui.i18n.LocalStrings

/** The full explanation of an item, shown in lessons and after answering a review. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ItemDetails(
    item: StudyItem,
    onOpenItem: (ItemKey) -> Unit,
    onSpeak: ((String) -> Unit)?,
    onSaveMnemonic: ((kind: String, text: String) -> Unit)? = null,
    sections: Set<DetailSection> = DetailSection.entries.toSet(),
) {
    val s = LocalStrings.current
    Column(Modifier.fillMaxWidth()) {
        if (DetailSection.Meaning in sections) {
            SectionTitle(if (item.type == ItemType.Component) s.meaningQuestion(ItemType.Component) else s.meaning)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.meanings.joinToString(", "), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (item.meaningsDraft) Tag(s.translatedMarker)
            }
            if (item.meaningsDraft) {
                Text(item.englishMeanings.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (item.synonyms.isNotEmpty()) Text("${s.synonyms}: ${item.synonyms.joinToString(", ")}", style = MaterialTheme.typography.bodyMedium)
            item.twin?.let { JText(s.twinNote(item.display), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            item.word?.let { w ->
                val pos = w.senses.flatMap { it.pos }.distinct()
                if (pos.isNotEmpty()) Text(pos.joinToString(" · ") { posLabel(it) }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            MnemonicBlock(s.mnemonic, item.mnemonicMeaning, onSaveMnemonic?.let { save -> { t: String -> save("meaning", t) } })
        }

        if (DetailSection.Reading in sections && item.readingLabel != null) {
            SectionTitle(s.reading)
            Row(verticalAlignment = Alignment.CenterVertically) {
                JText(item.readingLabel, style = MaterialTheme.typography.headlineSmall)
                item.readingType?.let { ReadingTypeBadge(it, Modifier.padding(start = 12.dp)) }
                if (onSpeak != null && item.speechText != null) {
                    IconButton(onClick = { onSpeak(item.speechText) }) { Icon(Icons.AutoMirrored.Outlined.VolumeUp, contentDescription = s.speak) }
                }
            }
            if (item.pitch != null) PitchAccent(item.readingLabel, item.pitch, Modifier.padding(vertical = 4.dp))
            if (item.otherReadings.isNotEmpty()) {
                Text("${s.otherReadings}: ", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                JText(item.otherReadings.joinToString("、"), style = MaterialTheme.typography.bodyLarge)
            }
            MnemonicBlock(s.readingMnemonic, item.mnemonicReading, onSaveMnemonic?.let { save -> { t: String -> save("reading", t) } })
        }

        if (DetailSection.Related in sections) {
            if (item.components.isNotEmpty()) {
                SectionTitle(s.componentsTitle)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item.components.forEach { c ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ItemTile(c.glyph, ItemType.Component, size = 44.dp, onClick = { onOpenItem(c.key) })
                            Text(c.name(currentLang()), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            if (item.kanjiParts.isNotEmpty()) {
                SectionTitle(s.kanjiInWord)
                item.kanjiParts.forEach { k ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        ItemTile(k.literal, ItemType.Kanji, size = 44.dp, onClick = { onOpenItem(k.key) })
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(k.meaningsIn(currentLang()).take(3).joinToString(", "), style = MaterialTheme.typography.bodyLarge)
                            k.primaryReading?.let { JText(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
            if (item.kanjiUsingComponent.isNotEmpty()) {
                SectionTitle(s.usedInKanji)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item.kanjiUsingComponent.forEach { k -> ItemTile(k.literal, ItemType.Kanji, size = 44.dp, onClick = { onOpenItem(k.key) }) }
                }
            }
            if (item.exampleWords.isNotEmpty()) {
                SectionTitle(s.exampleWords)
                item.exampleWords.forEach { w ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        ItemTile(w.form, ItemType.Word, size = 40.dp, onClick = { onOpenItem(w.summary.copy(form = w.form).key) })
                        Column(Modifier.padding(start = 12.dp)) {
                            JText(w.summary.reading, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(w.summary.glosses.take(3).joinToString(", "), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                        }
                    }
                }
            }
            if (item.sentences.isNotEmpty()) {
                SectionTitle(s.exampleSentences)
                item.sentences.forEach { sentence ->
                    Panel(Modifier.padding(bottom = 8.dp)) {
                        JText(sentence.japanese, style = MaterialTheme.typography.bodyLarge)
                        val translation = if (currentLang() == dev.laxa.mojimichi.core.model.Lang.Indonesian) sentence.indonesian ?: sentence.english else sentence.english
                        Text(translation, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

enum class DetailSection { Meaning, Reading, Related }

@Composable
fun currentLang(): dev.laxa.mojimichi.core.model.Lang = dev.laxa.mojimichi.ui.i18n.LocalMeaningLang.current

@Composable
private fun MnemonicBlock(title: String, mnemonic: Mnemonic?, onSave: ((String) -> Unit)?) {
    val s = LocalStrings.current
    var editing by remember(mnemonic) { mutableStateOf(false) }
    var text by remember(mnemonic) { mutableStateOf(if (mnemonic?.mine == true) mnemonic.text else "") }
    Panel(Modifier.padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            when {
                mnemonic?.mine == true -> Tag(s.myMnemonic)
                mnemonic?.draft == true -> Tag(s.draftLabel)
            }
        }
        if (editing && onSave != null) {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(top = 8.dp), minLines = 2)
            Row {
                TextButton(onClick = { editing = false }) { Text(s.cancel) }
                TextButton(onClick = { onSave(text); editing = false }) { Text(s.save) }
            }
        } else {
            Text(mnemonic?.text ?: s.noMnemonic, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
            if (onSave != null) TextButton(onClick = { editing = true }) { Text(s.writeOwnMnemonic) }
        }
    }
}

/** Short readable labels for the most common JMdict part-of-speech tags. */
fun posLabel(tag: String): String = when {
    tag == "n" -> "noun"
    tag == "vs" -> "suru verb"
    tag == "adj-i" || tag == "adj-ix" -> "i-adjective"
    tag == "adj-na" -> "na-adjective"
    tag == "adj-no" -> "no-adjective"
    tag == "adv" -> "adverb"
    tag == "v1" -> "ichidan verb"
    tag.startsWith("v5") -> "godan verb"
    tag == "vk" -> "kuru verb"
    tag == "vt" -> "transitive"
    tag == "vi" -> "intransitive"
    tag == "exp" -> "expression"
    tag == "pn" -> "pronoun"
    tag == "ctr" -> "counter"
    tag == "suf" -> "suffix"
    tag == "n-suf" -> "noun suffix"
    tag == "pref" -> "prefix"
    tag == "int" -> "interjection"
    tag == "conj" -> "conjunction"
    tag == "prt" -> "particle"
    tag == "num" -> "numeric"
    else -> tag
}
