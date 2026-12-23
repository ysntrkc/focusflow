package dev.ysntrkc.focusflow.android.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.action.actionStartService
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.layout.wrapContentSize
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.ysntrkc.focusflow.android.FocusFlowApplication
import dev.ysntrkc.focusflow.android.MainActivity
import dev.ysntrkc.focusflow.android.R
import dev.ysntrkc.focusflow.android.entry.CaptureActivity
import dev.ysntrkc.focusflow.android.sync.SyncWorker
import dev.ysntrkc.focusflow.android.timer.SystemClockFace
import dev.ysntrkc.focusflow.android.timer.TimerAction
import dev.ysntrkc.focusflow.android.timer.TimerService
import dev.ysntrkc.focusflow.ui.theme.DarkColors
import dev.ysntrkc.focusflow.ui.theme.FocusColors
import dev.ysntrkc.focusflow.ui.theme.LightColors
import dev.ysntrkc.focusflow.ui.theme.ThemeChoice
import kotlinx.coroutines.flow.first

/** Both home-screen widgets: the timer with its button, and on the larger one the quick capture. */
sealed class FocusWidget(private val medium: Boolean) : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as FocusFlowApplication
        val first = app.timer.widget.first()
        provideContent {
            val model by app.timer.widget.collectAsState(first)
            val theme by app.preferences.theme.collectAsState()
            WidgetContent(model, WidgetColors(theme), medium)
        }
    }
}

class SmallWidget : FocusWidget(medium = false)

class MediumWidget : FocusWidget(medium = true)

/** Every 30 minutes the launcher asks for an update; that is also when a closed app looks for news. */
abstract class FocusWidgetReceiver : GlanceAppWidgetReceiver() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        SyncWorker.enqueue(context)
    }
}

class SmallWidgetReceiver : FocusWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SmallWidget()
}

class MediumWidgetReceiver : FocusWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MediumWidget()
}

suspend fun updateWidgets(context: Context) {
    SmallWidget().updateAll(context)
    MediumWidget().updateAll(context)
}

/** The app's tokens; the theme chosen in Ayarlar holds here too, and "Sistem" follows the phone. */
class WidgetColors(theme: ThemeChoice) {
    private val day = if (theme == ThemeChoice.DARK) DarkColors else LightColors
    private val night = if (theme == ThemeChoice.LIGHT) LightColors else DarkColors

    fun of(token: FocusColors.() -> Color): ColorProvider = ColorProvider(day = day.token(), night = night.token())

    fun tint(views: RemoteViews, id: Int, context: Context, token: FocusColors.() -> Color) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setColorInt(id, "setTextColor", day.token().toArgb(), night.token().toArgb())
        } else {
            views.setTextColor(id, of(token).getColor(context).toArgb())
        }
    }
}

private fun WidgetTone.color(): FocusColors.() -> Color = when (this) {
    WidgetTone.FOCUS -> { { hema } }
    WidgetTone.FLOW -> { { eosin } }
    WidgetTone.BREAK -> { { sage } }
}

@Composable
fun WidgetContent(model: WidgetModel, colors: WidgetColors, medium: Boolean) {
    val context = LocalContext.current
    val openApp = actionStartActivity(Intent(context, MainActivity::class.java))
    val main = model.action?.let {
        actionStartService(TimerService.actionIntent(context, it, model.sessionId, model.taskId), isForegroundService = true)
    } ?: openApp
    val frame = GlanceModifier.fillMaxSize().appWidgetBackground().background(colors.of { surface }).cornerRadius(20.dp).clickable(openApp)

    if (!medium) {
        Row(frame.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(GlanceModifier.defaultWeight()) {
                Label(model.label, colors.of(model.tone.color()), 12.sp)
                if (model.clock != null) Clock(model, colors, medium = false) else Title(model.title.orEmpty(), colors, 14.sp, lines = 1)
            }
            // Two cells leave no room for words beside the clock.
            model.action?.let {
                Spacer(GlanceModifier.width(8.dp))
                Box(GlanceModifier.size(44.dp).background(colors.of { hema }).cornerRadius(22.dp).clickable(main), Alignment.Center) {
                    Image(ImageProvider(iconOf(it)), model.button, GlanceModifier.size(20.dp), colorFilter = ColorFilter.tint(colors.of { hemaInk }))
                }
            }
        }
        return
    }
    Column(frame.padding(16.dp)) {
        Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
            Column(GlanceModifier.defaultWeight()) {
                Label(model.label, colors.of(model.tone.color()), 13.sp)
                model.title?.let { Title(it, colors, 16.sp, lines = if (model.clock == null) 2 else 1) }
            }
            if (model.clock != null) {
                Spacer(GlanceModifier.width(12.dp))
                Clock(model, colors, medium = true)
            }
        }
        Row(GlanceModifier.fillMaxWidth().padding(top = 8.dp)) {
            WidgetButton(model.button, main, colors.of { hema }, colors.of { hemaInk }, GlanceModifier.defaultWeight())
            model.quickAdd?.let {
                Spacer(GlanceModifier.width(8.dp))
                val capture = actionStartActivity(CaptureActivity.intent(context))
                WidgetButton(it, capture, colors.of { hemaSoft }, colors.of { hema }, GlanceModifier.defaultWeight())
            }
        }
    }
}

private fun iconOf(action: TimerAction): Int = when (action) {
    TimerAction.PAUSE -> R.drawable.ic_pause
    TimerAction.SKIP_BREAK -> R.drawable.ic_skip
    else -> R.drawable.ic_play
}

@Composable
private fun Label(text: String, color: ColorProvider, size: TextUnit) =
    Text(text, style = TextStyle(color = color, fontSize = size, fontWeight = FontWeight.Medium), maxLines = 1)

@Composable
private fun Title(text: String, colors: WidgetColors, size: TextUnit, lines: Int) =
    Text(text, style = TextStyle(color = colors.of { ink }, fontSize = size, fontWeight = FontWeight.Bold), maxLines = lines)

@Composable
private fun WidgetButton(text: String, action: Action, fill: ColorProvider, ink: ColorProvider, modifier: GlanceModifier = GlanceModifier) {
    Box(
        modifier.background(fill).cornerRadius(12.dp).padding(horizontal = 12.dp, vertical = 9.dp).clickable(action),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = TextStyle(color = ink, fontSize = 14.sp, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

@Composable
private fun Clock(model: WidgetModel, colors: WidgetColors, medium: Boolean) {
    val clock = model.clock ?: return
    if (clock is SystemClockFace.Still) {
        Text(clock.text, style = TextStyle(color = colors.of { ink }, fontSize = if (medium) 34.sp else 18.sp, fontWeight = FontWeight.Bold), maxLines = 1)
        return
    }
    val context = LocalContext.current
    val views = RemoteViews(context.packageName, if (medium) R.layout.widget_clock_medium else R.layout.widget_clock_small)
    val at = when (clock) {
        is SystemClockFace.CountDown -> clock.toMs
        is SystemClockFace.CountUp -> clock.fromMs
    }
    // The Chronometer counts on elapsed time.
    views.setChronometer(R.id.widget_clock, at - System.currentTimeMillis() + SystemClock.elapsedRealtime(), null, true)
    views.setChronometerCountDown(R.id.widget_clock, clock is SystemClockFace.CountDown)
    colors.tint(views, R.id.widget_clock, context) { ink }
    // Without a size it takes the whole row.
    AndroidRemoteViews(views, GlanceModifier.wrapContentSize())
}
