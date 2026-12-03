package dev.laxa.mojimichi.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.sp
import dev.laxa.mojimichi.core.model.ItemType
import dev.laxa.mojimichi.core.srs.Stage
import dev.laxa.mojimichi.data.user.ThemeMode

/** Colours for the three item types and the SRS stages, in light and dark variants. */
@Immutable
data class StudyColors(
    val component: Color,
    val kanji: Color,
    val word: Color,
    val onItem: Color,
    val correct: Color,
    val wrong: Color,
    val shake: Color,
    val readingQuestion: Color,
    val meaningQuestion: Color,
    val onQuestion: Color,
    /** Badges for the kind of kanji reading asked or shown (音 on'yomi, 訓 kun'yomi). */
    val onyomi: Color,
    val kunyomi: Color,
    val onReadingType: Color,
    val stages: Map<Stage, Color>,
    val locked: Color,
) {
    fun forType(type: ItemType) = when (type) {
        ItemType.Component -> component
        ItemType.Kanji -> kanji
        ItemType.Word -> word
    }
}

private val Vermilion = Color(0xFFC8442F)
private val Teal = Color(0xFF1E8A82)
private val Indigo = Color(0xFF4A4FB0)
private val Ink = Color(0xFF1F1B16)
private val Paper = Color(0xFFFBF8F3)

private val lightStudy = StudyColors(
    component = Teal,
    kanji = Vermilion,
    word = Indigo,
    onItem = Color.White,
    correct = Color(0xFF2E7D4F),
    wrong = Color(0xFFB3261E),
    shake = Color(0xFFB7791F),
    readingQuestion = Ink,
    meaningQuestion = Color(0xFFEDE7DD),
    onQuestion = Color.White,
    onyomi = Color(0xFFF2B544),
    kunyomi = Color(0xFF7CC4F0),
    onReadingType = Ink,
    stages = mapOf(
        Stage.Lesson to Color(0xFF9E9A93),
        Stage.Seed to Color(0xFFD9795F),
        Stage.Sprout to Color(0xFF7B6FC4),
        Stage.Bloom to Color(0xFF3C7DC4),
        Stage.Tree to Color(0xFF2F9E8F),
        Stage.Forest to Color(0xFF55524D),
    ),
    locked = Color(0xFFE2DDD5),
)

private val darkStudy = lightStudy.copy(
    component = Color(0xFF45B3A9),
    kanji = Color(0xFFE2664F),
    word = Color(0xFF7C80DB),
    readingQuestion = Color(0xFF0E0C0A),
    meaningQuestion = Color(0xFF2B2721),
    correct = Color(0xFF5BBF85),
    wrong = Color(0xFFF2766B),
    shake = Color(0xFFE0A84A),
    locked = Color(0xFF34302A),
    stages = lightStudy.stages + (Stage.Forest to Color(0xFF8F8A82)),
)

private val lightScheme: ColorScheme = lightColorScheme(
    primary = Vermilion,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDAD3),
    onPrimaryContainer = Color(0xFF3E0600),
    secondary = Teal,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC9EEE9),
    onSecondaryContainer = Color(0xFF00201E),
    tertiary = Indigo,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE0E0FF),
    onTertiaryContainer = Color(0xFF0B0D5C),
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    surfaceVariant = Color(0xFFEFE9E0),
    onSurfaceVariant = Color(0xFF4E473F),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F2EB),
    surfaceContainer = Color(0xFFF2ECE3),
    surfaceContainerHigh = Color(0xFFECE5DB),
    surfaceContainerHighest = Color(0xFFE6DFD4),
    outline = Color(0xFF80776D),
    outlineVariant = Color(0xFFD3CBC0),
)

private val darkScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFFFB4A6),
    onPrimary = Color(0xFF5F1508),
    primaryContainer = Color(0xFF8A2A1A),
    onPrimaryContainer = Color(0xFFFFDAD3),
    secondary = Color(0xFF8DD5CD),
    onSecondary = Color(0xFF003733),
    secondaryContainer = Color(0xFF00504A),
    onSecondaryContainer = Color(0xFFC9EEE9),
    tertiary = Color(0xFFBFC1FF),
    onTertiary = Color(0xFF1F2380),
    tertiaryContainer = Color(0xFF363A97),
    onTertiaryContainer = Color(0xFFE0E0FF),
    background = Color(0xFF16130F),
    onBackground = Color(0xFFEBE1D6),
    surface = Color(0xFF16130F),
    onSurface = Color(0xFFEBE1D6),
    surfaceVariant = Color(0xFF3A342D),
    onSurfaceVariant = Color(0xFFD3CBC0),
    surfaceContainerLowest = Color(0xFF110E0B),
    surfaceContainerLow = Color(0xFF1E1A16),
    surfaceContainer = Color(0xFF231F1A),
    surfaceContainerHigh = Color(0xFF2D2924),
    surfaceContainerHighest = Color(0xFF38332E),
    outline = Color(0xFF9C9389),
    outlineVariant = Color(0xFF4E473F),
)

val LocalStudyColors = staticCompositionLocalOf { lightStudy }

/** Japanese text must carry a Japanese locale so the system font draws Japanese, not Chinese, glyph shapes. */
val JapaneseLocale = LocaleList("ja-JP")

fun TextStyle.japanese(): TextStyle = copy(localeList = JapaneseLocale)

private val typography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontWeight = FontWeight.Normal),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
    )
}

/** Every style with the Japanese locale, for a Japanese interface. */
private val japaneseTypography = typography.run {
    copy(
        displayLarge = displayLarge.japanese(), displayMedium = displayMedium.japanese(), displaySmall = displaySmall.japanese(),
        headlineLarge = headlineLarge.japanese(), headlineMedium = headlineMedium.japanese(), headlineSmall = headlineSmall.japanese(),
        titleLarge = titleLarge.japanese(), titleMedium = titleMedium.japanese(), titleSmall = titleSmall.japanese(),
        bodyLarge = bodyLarge.japanese(), bodyMedium = bodyMedium.japanese(), bodySmall = bodySmall.japanese(),
        labelLarge = labelLarge.japanese(), labelMedium = labelMedium.japanese(), labelSmall = labelSmall.japanese(),
    )
}

/** [japaneseInterface]: draw all text with Japanese glyph shapes, not only Japanese content. */
@Composable
fun MojimichiTheme(mode: ThemeMode, japaneseInterface: Boolean = false, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    CompositionLocalProvider(LocalStudyColors provides if (dark) darkStudy else lightStudy) {
        MaterialTheme(colorScheme = if (dark) darkScheme else lightScheme, typography = if (japaneseInterface) japaneseTypography else typography, content = content)
    }
}

object Studio {
    val colors: StudyColors @Composable get() = LocalStudyColors.current
}
