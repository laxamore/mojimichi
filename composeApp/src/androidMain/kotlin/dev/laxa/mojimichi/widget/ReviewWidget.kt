package dev.laxa.mojimichi.widget

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.laxa.mojimichi.MainActivity
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.data.user.StudyRepository
import dev.laxa.mojimichi.study.AppClock
import dev.laxa.mojimichi.ui.i18n.stringsFor
import kotlinx.coroutines.flow.first
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** Home-screen widget: reviews due now. */
class ReviewWidget : GlanceAppWidget(), KoinComponent {
    private val study: StudyRepository by inject()
    private val settings: SettingsRepository by inject()
    private val clock: AppClock by inject()

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val due = runCatching { study.dueCount(clock.now()).first() }.getOrDefault(0L)
        val strings = stringsFor(runCatching { settings.current().appLang }.getOrDefault(dev.laxa.mojimichi.core.model.Lang.English))
        provideContent {
            Column(
                modifier = GlanceModifier.fillMaxSize().cornerRadius(20.dp).background(Color(0xFFC8442F)).padding(12.dp)
                    .clickable(actionStartActivity<MainActivity>()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("$due", style = TextStyle(color = ColorProvider(Color.White), fontSize = 34.sp, fontWeight = FontWeight.Bold))
                Text(strings.reviews, style = TextStyle(color = ColorProvider(Color.White), fontSize = 14.sp))
            }
        }
    }
}

class ReviewWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ReviewWidget()
}
