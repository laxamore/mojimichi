package dev.laxa.mojimichi.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.laxa.mojimichi.core.model.ItemType
import dev.laxa.mojimichi.core.srs.DAY_MS
import dev.laxa.mojimichi.core.srs.HOUR_MS
import dev.laxa.mojimichi.core.srs.Stage
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import dev.laxa.mojimichi.ui.i18n.Strings
import dev.laxa.mojimichi.ui.theme.Studio
import dev.laxa.mojimichi.ui.theme.japanese

/** Text that may contain Japanese: always tagged with a Japanese locale for correct glyph shapes. */
@Composable
fun JText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
) {
    Text(
        text = text,
        modifier = modifier,
        style = style.japanese(),
        color = color,
        fontSize = fontSize,
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { JText(title, style = MaterialTheme.typography.titleLarge, maxLines = 1) },
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = LocalStrings.current.back) }
        },
        actions = actions,
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier = modifier.padding(top = 20.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        letterSpacing = 1.2.sp,
    )
}

@Composable
fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth().let { if (onClick != null) it.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick) else it },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

/** A coloured tile showing an item's character(s), as used in grids and lists. */
@Composable
fun ItemTile(
    text: String,
    type: ItemType,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
    stage: Stage? = null,
    locked: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = Studio.colors
    val bg = if (locked) colors.locked else colors.forType(type)
    Box(
        modifier = modifier
            .size(width = if (text.length > 1) size * (0.55f + 0.45f * text.length.coerceAtMost(4)) else size, height = size)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
        contentAlignment = Alignment.Center,
    ) {
        JText(
            text,
            color = if (locked) MaterialTheme.colorScheme.onSurfaceVariant else colors.onItem,
            fontSize = (size.value * if (text.length > 1) 0.42f else 0.55f).sp,
            maxLines = 1,
        )
        if (stage != null && !locked) {
            Box(
                Modifier.align(Alignment.BottomEnd).padding(4.dp).size(8.dp).clip(CircleShape)
                    .background(colors.stages.getValue(stage)),
            )
        }
    }
}

@Composable
fun Tag(text: String, color: Color = MaterialTheme.colorScheme.secondaryContainer, textColor: Color = MaterialTheme.colorScheme.onSecondaryContainer) {
    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(color).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = textColor)
    }
}

/** 音 On'yomi or 訓 Kun'yomi: which kind of kanji reading is asked for or shown. */
@Composable
fun ReadingTypeBadge(type: String, modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    val on = type == "on"
    val fg = Studio.colors.onReadingType
    Row(
        modifier.clip(RoundedCornerShape(8.dp)).background(if (on) Studio.colors.onyomi else Studio.colors.kunyomi)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        JText(if (on) "音" else "訓", style = MaterialTheme.typography.labelLarge, color = fg)
        Spacer(Modifier.width(4.dp))
        Text(if (on) s.onyomi else s.kunyomi, style = MaterialTheme.typography.labelLarge, color = fg)
    }
}

/**
 * The "translated" tag on machine-translated meanings. The English they came from stays hidden
 * until the tag is tapped ([open], [onToggle]), so Indonesian mode reads as Indonesian.
 */
@Composable
fun TranslatedTag(open: Boolean, onToggle: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onToggle)) {
        Tag(LocalStrings.current.translatedMarker + if (open) " ▴" else " ▾")
    }
}

@Composable
fun StageTag(stage: Stage) {
    val c = Studio.colors.stages.getValue(stage)
    Tag(LocalStrings.current.stage(stage), color = c, textColor = Color.White)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagRow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
fun Loading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(16.dp))
            action()
        }
    }
}

@Composable
fun LabeledValue(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        JText(value, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Small bar chart for review forecasts and daily counts. */
@Composable
fun Bars(values: List<Int>, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, labels: List<String>? = null) {
    val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(72.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            values.forEach { v ->
                Box(
                    Modifier.weight(1f).height((4 + 68 * v / max).dp).clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        .background(if (v == 0) MaterialTheme.colorScheme.surfaceVariant else color),
                )
            }
        }
        if (labels != null) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                labels.forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center) }
            }
        }
    }
}

@Composable
fun Dot(color: Color, size: Dp = 10.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color))
}

@Composable
fun RowSpacer(width: Dp = 8.dp) = Spacer(Modifier.width(width))

@Composable
fun ColSpacer(height: Dp = 8.dp) = Spacer(Modifier.height(height))

@Composable
fun BigNumber(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** "in 3 h", "tomorrow", "now". */
fun relativeTime(target: Long, now: Long, s: Strings): String {
    val diff = target - now
    return when {
        diff <= 60_000 -> s.now
        diff < HOUR_MS -> s.inMinutes((diff / 60_000).toInt().coerceAtLeast(1))
        diff < DAY_MS -> s.inHours((diff / HOUR_MS).toInt())
        else -> s.inDays(((diff + DAY_MS / 2) / DAY_MS).toInt())
    }
}

fun percent(x: Double): Int = (x * 100).toInt()
