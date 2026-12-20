import { Pause, Play } from 'lucide-react'
import { Link } from 'react-router'
import { defaultUserSettings } from '../api/phase1'
import { useActiveTasksQuery, useSettingsQuery } from '../api/queries'
import { t } from '../i18n'
import { formatCountdown } from '../lib/date'
import { isFlowFocus, modePhaseLabel } from '../timer/clock'
import { phaseTone, toneText } from '../timer/phaseTone'
import { useRemaining, useTimer, useTimerCommands } from '../timer/TimerProvider'
import { ProgressRing } from '../ui/ProgressRing'

/** The running timer in the rail, for pages without the "Now" panel (design §2.6). */
export function TimerPill({ collapsed }: { collapsed: boolean }) {
  const { snapshot } = useTimer()
  const remaining = useRemaining()
  const commands = useTimerCommands()
  const settings = useSettingsQuery().data ?? defaultUserSettings
  const activeTasks = useActiveTasksQuery(Boolean(snapshot?.taskId))

  if (!snapshot || snapshot.status === 'IDLE') return null

  const isRunning = snapshot.status === 'RUNNING'
  const isFlow = isFlowFocus(snapshot)
  const tone = phaseTone(snapshot.phase, snapshot.mode)
  const phase = isRunning
    ? modePhaseLabel(snapshot.phase, snapshot.mode)
    : t('timer.paused', { phase: modePhaseLabel(snapshot.phase, snapshot.mode) })
  const time = isFlow ? `↑ ${formatCountdown(remaining)}` : formatCountdown(remaining)
  const planned = snapshot.phase === 'FOCUS'
    ? settings.focusMinutes * 60
    : snapshot.phase === 'LONG_BREAK' ? settings.longBreakMinutes * 60 : settings.shortBreakMinutes * 60
  const lap = Math.max(planned, isFlow ? 1 : remaining, 1)
  const value = isFlow ? (remaining % lap) / lap : 1 - remaining / lap
  const task = snapshot.taskId ? activeTasks.data?.find((item) => item.id === snapshot.taskId) : undefined

  return (
    <div className={`card mb-2.5 flex items-center gap-2.5 rounded-[12px] p-2.5 ${collapsed ? 'justify-center' : ''}`}>
      <Link
        to="/focus"
        aria-label={t('now.pill', { phase, time })}
        title={collapsed ? t('now.pill', { phase, time }) : undefined}
        className="flex min-w-0 flex-1 items-center gap-2.5 text-ink no-underline"
      >
        <ProgressRing value={value} size={30} stroke={3} tone={tone} />
        {!collapsed && (
          <span className="flex min-w-0 flex-1 flex-col leading-tight">
            <span className="duration-num text-[0.9375rem] font-bold">
              {time} <span className={`text-[0.75rem] font-semibold ${toneText[tone]}`}>{phase}</span>
            </span>
            {task && <span className="truncate text-[0.75rem] text-ink-soft">{task.title}</span>}
          </span>
        )}
      </Link>
      {!collapsed && (
        <button
          type="button"
          aria-label={isRunning ? t('timer.pause') : t('timer.resume')}
          disabled={commands.isPending}
          onClick={() => { void (isRunning ? commands.pause() : commands.resume()) }}
          className="inline-flex size-7 shrink-0 items-center justify-center rounded-[8px] bg-hema-soft text-hema disabled:opacity-55"
        >
          {isRunning ? <Pause className="size-3" fill="currentColor" aria-hidden="true" /> : <Play className="size-3" fill="currentColor" aria-hidden="true" />}
        </button>
      )}
    </div>
  )
}
