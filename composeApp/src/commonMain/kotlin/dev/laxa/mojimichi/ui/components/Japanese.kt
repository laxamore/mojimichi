package dev.laxa.mojimichi.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.laxa.mojimichi.core.kana.Kana
import dev.laxa.mojimichi.core.kana.Romaji
import dev.laxa.mojimichi.data.dict.FuriganaSegment
import dev.laxa.mojimichi.ui.theme.japanese

/**
 * The answer box. For readings, romaji is converted to hiragana as it is typed, so no Japanese
 * keyboard is needed.
 */
@Composable
fun AnswerField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    reading: Boolean,
    placeholder: String,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    focusRequester: FocusRequester? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { v ->
            if (reading) {
                val converted = Romaji.convert(v.text)
                onValueChange(TextFieldValue(converted, TextRange(converted.length)))
            } else {
                onValueChange(v)
            }
        },
        modifier = modifier.fillMaxWidth().let { if (focusRequester != null) it.focusRequester(focusRequester) else it },
        enabled = enabled,
        singleLine = true,
        placeholder = { Text(placeholder, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
        textStyle = MaterialTheme.typography.headlineSmall.japanese().copy(textAlign = TextAlign.Center),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = if (reading) KeyboardType.Password else KeyboardType.Text,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = containerColor,
            unfocusedContainerColor = containerColor,
            disabledContainerColor = containerColor,
        ),
        shape = MaterialTheme.shapes.large,
    )
}

/** Furigana above each kanji segment. */
@Composable
fun FuriganaText(segments: List<FuriganaSegment>, fontSize: TextUnit = 40.sp, color: Color = Color.Unspecified) {
    Row(verticalAlignment = Alignment.Bottom) {
        segments.forEach { seg ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // Color.Unspecified.copy(alpha = …) is opaque black, invisible on the dark theme.
                val readingColor = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else color.copy(alpha = 0.85f)
                JText(seg.reading ?: " ", fontSize = fontSize * 0.38f, color = readingColor)
                JText(seg.text, fontSize = fontSize, color = color)
            }
        }
    }
}

/**
 * Pitch accent drawn over the kana (Kanjium notation: the mora after which pitch drops,
 * 0 = no drop). Only the first pattern is drawn when several are listed.
 */
@Composable
fun PitchAccent(reading: String, pitch: String, modifier: Modifier = Modifier) {
    val drop = pitch.split(',').firstOrNull()?.trim()?.toIntOrNull() ?: return
    val morae = morae(Kana.toHiragana(reading))
    if (morae.isEmpty()) return
    val high = morae.indices.map { i ->
        when (drop) {
            0 -> i > 0
            1 -> i == 0
            else -> i in 1 until drop
        }
    }
    val lineColor = MaterialTheme.colorScheme.primary
    Column(modifier) {
        Canvas(Modifier.width((morae.size * 26 + 26).dp).height(18.dp)) {
            val w = 26.dp.toPx()
            fun y(h: Boolean) = if (h) 3.dp.toPx() else size.height - 3.dp.toPx()
            val points = high.mapIndexed { i, h -> Offset(w * i + w / 2, y(h)) } +
                Offset(w * morae.size + w / 2, y(drop == 0))
            points.zipWithNext().forEach { (a, b) -> drawLine(lineColor, a, b, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round) }
            points.dropLast(1).forEach { drawCircle(lineColor, 3.dp.toPx(), it) }
            drawCircle(lineColor, 3.dp.toPx(), points.last(), alpha = 0.4f)
        }
        Row(horizontalArrangement = Arrangement.Start) {
            morae.forEach { m -> JText(m, Modifier.width(26.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium) }
        }
    }
}

/** Splits kana into morae: small ゃゅょぁぃぅぇぉ join the previous kana. */
fun morae(kana: String): List<String> {
    val out = mutableListOf<String>()
    for (c in kana) {
        if (c in "ゃゅょぁぃぅぇぉゎャュョァィゥェォヮ" && out.isNotEmpty()) out[out.size - 1] = out.last() + c else out += c.toString()
    }
    return out
}

@Composable
fun ReadingLine(label: String, readings: List<String>) {
    if (readings.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, Modifier.width(120.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        JText(readings.joinToString("、"), style = MaterialTheme.typography.bodyLarge)
    }
}
