package dev.laxa.mojimichi.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.platform.AppInfo
import dev.laxa.mojimichi.platform.Links
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** What a report can be about. */
enum class ReportTopic { Meaning, Reading, Translation, Mnemonic, Other }

/** What is being reported: [label] as shown (空), [key] the item or entry it identifies. */
data class ReportSubject(val label: String, val key: String)

/**
 * A small flag that opens a pre-filled GitHub issue about [subject]. Hidden when the build has no
 * issues repository. The learner picks what is wrong and may add a note; everything else (item,
 * languages, app and data version) is filled in for them.
 */
@Composable
fun ReportButton(subject: ReportSubject, modifier: Modifier = Modifier) {
    val info = koinInject<AppInfo>()
    val repo = info.issuesRepo ?: return
    val s = LocalStrings.current
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = modifier) {
        Icon(Icons.Outlined.Flag, s.reportProblem, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) ReportDialog(subject, repo, info.version, onDismiss = { open = false })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReportDialog(subject: ReportSubject, repo: String, version: String, onDismiss: () -> Unit) {
    val s = LocalStrings.current
    val links = koinInject<Links>()
    val settings = koinInject<SettingsRepository>()
    val scope = rememberCoroutineScope()
    var topic by remember { mutableStateOf<ReportTopic?>(null) }
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { JText(s.reportTitle(subject.label)) },
        text = {
            Column {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReportTopic.entries.forEach { t ->
                        FilterChip(selected = topic == t, onClick = { topic = t }, label = { Text(s.reportTopic(t)) })
                    }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(s.reportNote) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    minLines = 2,
                )
                Text(s.reportGithubNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = topic != null, onClick = {
                val t = topic ?: return@TextButton
                scope.launch {
                    val st = settings.current()
                    links.open(issueUrl(repo, subject, t, note, "app ${st.appLang.code}, meanings ${st.meaningLang.code}", version))
                    onDismiss()
                }
            }) { Text(s.reportOpen) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } },
    )
}

/** A GitHub "new issue" link with the report filled in (in English, for whoever triages it). */
fun issueUrl(repo: String, subject: ReportSubject, topic: ReportTopic, note: String, languages: String, version: String): String {
    val title = "${topic.name}: ${subject.label}"
    val body = buildString {
        appendLine("**Item:** ${subject.label} (`${subject.key}`)")
        appendLine("**Problem:** ${topic.name}")
        appendLine("**Languages:** $languages")
        appendLine("**App version:** $version")
        appendLine()
        appendLine("**Details:**")
        appendLine(note.trim().ifEmpty { "_(none)_" })
    }
    return "https://github.com/$repo/issues/new?title=${urlEncode(title)}&body=${urlEncode(body)}"
}

/** Percent-encodes [text] as UTF-8 for a URL query value. */
fun urlEncode(text: String): String = buildString {
    for (b in text.encodeToByteArray()) {
        val c = b.toInt() and 0xFF
        if (c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code || c.toChar() in "-._~") {
            append(c.toChar())
        } else {
            append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 0xF])
        }
    }
}
