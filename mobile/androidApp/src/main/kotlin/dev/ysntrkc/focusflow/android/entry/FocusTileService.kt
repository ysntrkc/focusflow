package dev.ysntrkc.focusflow.android.entry

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.text.format.DateFormat
import dev.ysntrkc.focusflow.android.FocusFlowApplication
import dev.ysntrkc.focusflow.android.MainActivity
import dev.ysntrkc.focusflow.android.R
import dev.ysntrkc.focusflow.android.timer.SystemClockFace
import dev.ysntrkc.focusflow.android.timer.TimerAction
import dev.ysntrkc.focusflow.android.timer.TimerService
import dev.ysntrkc.focusflow.android.timer.TimerView
import dev.ysntrkc.focusflow.android.timer.clockFaceOf
import dev.ysntrkc.focusflow.android.timer.mainAction
import dev.ysntrkc.focusflow.timer.isActive
import dev.ysntrkc.focusflow.ui.focus.timerLabel
import dev.ysntrkc.focusflow.ui.i18n.Strings
import dev.ysntrkc.focusflow.ui.i18n.stringsFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Date

/** "Odak" in Quick Settings: a tap starts, pauses or resumes; during a break it skips the break. */
class FocusTileService : TileService() {
    private val app get() = application as FocusFlowApplication
    private var scope: CoroutineScope? = null
    private var shown: TimerView? = null

    override fun onStartListening() {
        scope?.cancel()
        scope = MainScope().also {
            it.launch {
                combine(app.timer.view, app.preferences.locale) { view, locale -> view to stringsFor(locale) }.collect { (view, strings) ->
                    shown = view
                    show(view, strings)
                }
            }
        }
    }

    override fun onStopListening() {
        scope?.cancel()
        scope = null
    }

    override fun onClick() {
        val view = shown
        val signedIn = view?.session != null
        val timer = view?.timer?.takeIf { it.isActive }
        val started = signedIn && TimerService.start(this, TimerService.actionIntent(this, mainAction(timer), timer?.sessionId))
        if (!started) openApp(if (signedIn && timer == null) MainActivity.ACTION_START_FOCUS else null)
    }

    private fun show(view: TimerView, strings: Strings) {
        val tile = qsTile ?: return
        val timer = view.timer?.takeIf { it.isActive }
        tile.state = if (timer != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, R.drawable.ic_stat_timer)
        tile.label = timer?.let(strings::timerLabel) ?: strings.phaseFocus
        tile.subtitle = if (timer == null) {
            view.next?.title ?: strings.startFocus
        } else {
            // A tile cannot tick, so it shows when the phase ends.
            when (val clock = clockFaceOf(timer, view.session!!.timer.nowMs(), System.currentTimeMillis())) {
                is SystemClockFace.CountDown -> strings.until(DateFormat.getTimeFormat(this).format(Date(clock.toMs)))
                is SystemClockFace.Still -> clock.text
                is SystemClockFace.CountUp -> view.task
            }
        }
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp(action: String?) {
        val intent = Intent(this, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
