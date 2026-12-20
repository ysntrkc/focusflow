import { ExternalLink, PictureInPicture2, Zap } from 'lucide-react'
import { Link } from 'react-router'
import { defaultUserSettings } from '../api/phase1'
import { useActiveTasksQuery, useSettingsQuery, useTodayDate, useWeekQuery } from '../api/queries'
import type { TimerSnapshot } from '../api/timer'
import { WeeklyGoalBar } from '../history/WeeklyGoalBar'
import { t } from '../i18n'
import { formatCountdown, formatFocusedSeconds, safeExternalHref, weekStartDate } from '../lib/date'
import { isNativeApp, toggleMini } from '../native'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'
import { ExternalAnchor } from '../ui/ExternalLink'
import { ProgressRing } from '../ui/ProgressRing'
import { isFlowFocus, modePhaseLabel, phaseLabel } from './clock'
import { phaseTone, toneBg, toneText, toneWash, type PhaseTone } from './phaseTone'
import { useRemaining, useTimer, useTimerCommands } from './TimerProvider'

/** Planned length of the running phase in seconds, from settings; grows if the timer was extended. */
function plannedSeconds(snapshot: TimerSnapshot, settings: typeof defaultUserSettings, remaining: number): number {
  const base = snapshot.phase === 'FOCUS'
    ? settings.focusMinutes * 60
    : snapshot.phase === 'LONG_BREAK'
      ? settings.longBreakMinutes * 60
      : settings.shortBreakMinutes * 60
  return Math.max(base, remaining, 1)
}

function RingClock({
  snapshot,
  isIdle,
  isFlow,
  idleSeconds,
  tone,
  settings,
}: {
  snapshot: TimerSnapshot | null
  isIdle: boolean
  isFlow: boolean
  idleSeconds: number
  tone: PhaseTone
  settings: typeof defaultUserSettings
}) {
  const remaining = useRemaining()
  const seconds = isIdle ? idleSeconds : remaining
  let value = 0
  let caption = t('now.ready')
  if (!isIdle && snapshot) {
    if (isFlow) {
      // Flow counts up; the ring fills once per planned focus length.
      const lap = settings.focusMinutes * 60
      value = lap > 0 ? (remaining % lap) / lap : 0
      caption = t('now.flowElapsed')
    } else {
      const total = plannedSeconds(snapshot, settings, remaining)
      value = 1 - remaining / total
      caption = t('now.remainingOf', { minutes: Math.round(total / 60) })
    }
  }
  return (
    <ProgressRing value={value} size={188} stroke={7} tone={tone}>
      <p className="duration-num text-[2.875rem] leading-none font-light text-ink">
        {!isIdle && isFlow ? `↑ ${formatCountdown(seconds)}` : formatCountdown(seconds)}
      </p>
      <p className="mt-1 text-[0.78125rem] text-ink-faint">{caption}</p>
    </ProgressRing>
  )
}

function TodayCard() {
  const { date } = useTodayDate()
  const week = useWeekQuery(date ? weekStartDate(date) : '')
  if (!week.data) return null
  const todaySeconds = week.data.days.find((day) => day.date === date)?.focusedSeconds ?? 0
  return (
    <Card as="section" aria-labelledby="now-today" className="space-y-3 px-[18px] py-4">
      <h2 id="now-today" className="text-[0.8125rem] font-bold tracking-[0.04em] text-ink-faint uppercase">
        {t('now.today')}
      </h2>
      <p className="duration-num text-[1.75rem] leading-tight font-semibold tracking-[-0.01em]" aria-label={t('now.todayTotal')}>
        {formatFocusedSeconds(todaySeconds) || t('now.noFocusYet')}
      </p>
      <div className="border-t border-line pt-3">
        <WeeklyGoalBar focusedSeconds={week.data.focusedSeconds} goalSeconds={week.data.goalSeconds} />
      </div>
    </Card>
  )
}

/** Desktop "Now" panel (design §2.6): the timer with a progress ring, then today's focus. */
export function NowPanel() {
  const { snapshot, isOffline, distractions } = useTimer()
  const commands = useTimerCommands()
  const settingsQuery = useSettingsQuery()
  const activeTasksQuery = useActiveTasksQuery(Boolean(snapshot?.taskId))

  const settings = settingsQuery.data ?? defaultUserSettings
  const isIdle = !snapshot || snapshot.status === 'IDLE'
  const isRunning = snapshot?.status === 'RUNNING'
  const isPaused = snapshot?.status === 'PAUSED'
  const isBreakPhase = snapshot ? snapshot.phase !== 'FOCUS' : false
  const isFlow = !isIdle && isFlowFocus(snapshot ?? undefined)

  const activeTask = snapshot?.taskId
    ? activeTasksQuery.data?.find((task) => task.id === snapshot.taskId) ?? null
    : null

  const suggestedNextPhase = snapshot?.suggestedNextPhase ?? 'FOCUS'
  const suggestedBreakSeconds = snapshot?.suggestedBreakSeconds
    ?? (suggestedNextPhase === 'LONG_BREAK'
      ? settings.longBreakMinutes * 60
      : settings.shortBreakMinutes * 60)
  const idleSeconds = suggestedNextPhase === 'FOCUS' ? settings.focusMinutes * 60 : suggestedBreakSeconds

  const tone: PhaseTone = isIdle || !snapshot
    ? (suggestedNextPhase === 'FOCUS' ? 'hema' : 'sage')
    : phaseTone(snapshot.phase, snapshot.mode)

  const phaseText = isIdle || !snapshot
    ? phaseLabel(suggestedNextPhase)
    : isPaused
      ? t('timer.paused', { phase: modePhaseLabel(snapshot.phase, snapshot.mode) })
      : modePhaseLabel(snapshot.phase, snapshot.mode)

  const returnHref = safeExternalHref(activeTask?.returnLink)
  const linkClass = 'min-h-8 text-[0.8125rem] font-medium text-ink-soft no-underline hover:text-ink disabled:opacity-55'

  return (
    <aside
      aria-label={t('timer.label')}
      className="sticky top-0 flex h-dvh w-[300px] shrink-0 flex-col gap-3.5 overflow-y-auto border-l border-line bg-ground px-4 py-5"
    >
      <Card as="section" className={`flex flex-col items-center gap-3 px-[18px] pt-[18px] pb-4 ${isIdle ? '' : toneWash[tone]}`}>
        <div className="flex items-center justify-between self-stretch">
          <p className={`inline-flex items-center gap-[7px] text-[0.8125rem] font-semibold ${toneText[tone]}`}>
            <span aria-hidden="true" className={`size-2 rounded-full ${toneBg[tone]}`} />
            {phaseText}
          </p>
          {isOffline && (
            <span className="rounded border border-line bg-surface px-1.5 py-0.5 text-[0.75rem] font-semibold text-ink-soft">
              {t('timer.offline')}
            </span>
          )}
        </div>

        <RingClock
          snapshot={snapshot ?? null}
          isIdle={isIdle}
          isFlow={isFlow}
          idleSeconds={idleSeconds}
          tone={tone}
          settings={settings}
        />

        {!isIdle && !isBreakPhase && (
          <div className="flex flex-col gap-0.5 self-stretch text-center">
            <p className="text-[0.90625rem] leading-snug font-semibold">
              {activeTask?.title ?? (isFlow ? t('timer.flow') : t('timer.freeFocus'))}
            </p>
            {snapshot?.intent && (
              <p className="text-[0.8125rem] leading-snug text-ink-soft">{snapshot.intent}</p>
            )}
          </div>
        )}

        {isIdle && snapshot && (
          <div className="flex flex-col items-stretch gap-2 self-stretch">
            <Button
              variant="primary"
              className="w-full"
              disabled={commands.isPending}
              onClick={() => {
                void commands.start({
                  phase: suggestedNextPhase,
                  durationSeconds: idleSeconds,
                })
              }}
            >
              {suggestedNextPhase === 'FOCUS'
                ? t('timer.startFocus')
                : suggestedNextPhase === 'LONG_BREAK' ? t('timer.startLongBreak') : t('timer.startShortBreak')}
            </Button>
            <div className="flex items-center justify-center gap-4">
              <Link to="/focus" className={linkClass}>{t('timer.focusPage')}</Link>
              {isNativeApp() && (
                <button type="button" className={`${linkClass} inline-flex items-center gap-1.5`} onClick={() => { void toggleMini().catch(() => undefined) }}>
                  <PictureInPicture2 className="size-3.5" aria-hidden="true" />
                  {t('timer.mini')}
                </button>
              )}
            </div>
          </div>
        )}

        {!isIdle && snapshot && (
          <>
            <div className="flex items-center gap-2 self-stretch">
              <Button
                variant="primary"
                className="flex-1"
                disabled={commands.isPending}
                onClick={() => { void (isRunning ? commands.pause() : commands.resume()) }}
              >
                {isRunning ? t('timer.pause') : t('timer.resume')}
              </Button>
              {!isBreakPhase && (
                <button
                  type="button"
                  aria-label={distractions > 0 ? t('timer.distractedCount', { count: distractions }) : t('timer.distracted')}
                  title={t('timer.distracted')}
                  disabled={commands.isPending}
                  onClick={() => commands.incrementDistractions()}
                  className="relative inline-flex size-11 shrink-0 items-center justify-center rounded-[10px] border border-line bg-surface text-ink-soft hover:text-ink disabled:opacity-55"
                >
                  <Zap className="size-[17px]" aria-hidden="true" />
                  {distractions > 0 && (
                    <span aria-hidden="true" className="absolute -top-1.5 -right-1.5 min-w-4 rounded-full bg-dab px-1 text-[0.625rem] leading-4 font-bold text-hema-ink">
                      {distractions}
                    </span>
                  )}
                </button>
              )}
              {isNativeApp() && (
                <button
                  type="button"
                  aria-label={t('timer.mini')}
                  title={t('timer.mini')}
                  onClick={() => { void toggleMini().catch(() => undefined) }}
                  className="inline-flex size-11 shrink-0 items-center justify-center rounded-[10px] border border-line bg-surface text-ink-soft hover:text-ink"
                >
                  <PictureInPicture2 className="size-[17px]" aria-hidden="true" />
                </button>
              )}
            </div>
            <div className="flex flex-wrap items-center justify-center gap-x-4">
              {!isFlow && (
                <button type="button" className={linkClass} disabled={commands.isPending} onClick={() => { void commands.extend(300) }}>
                  {t('timer.plusFive')}
                </button>
              )}
              {!isBreakPhase ? (
                <button type="button" className={linkClass} disabled={commands.isPending} onClick={() => { void commands.finish() }}>
                  {t('timer.finish')}
                </button>
              ) : (
                <button type="button" className={linkClass} disabled={commands.isPending} onClick={() => { void commands.discard() }}>
                  {t('timer.skipBreak')}
                </button>
              )}
              <Link to="/focus" className={`${linkClass} inline-flex items-center`}>{t('timer.focusPage')}</Link>
            </div>
          </>
        )}

        {!isIdle && !isBreakPhase && activeTask && (activeTask.resumeNote || returnHref) && (
          <div className="space-y-1 self-stretch border-t border-line pt-3">
            <p className="text-[0.8125rem] font-semibold text-ink-soft">{t('timer.resumeNote')}</p>
            {activeTask.resumeNote && <p className="text-[0.875rem] text-ink">{activeTask.resumeNote}</p>}
            {returnHref && (
              <ExternalAnchor
                href={returnHref}
                className="inline-flex items-center gap-1.5 text-[0.875rem] font-semibold text-hema"
              >
                <span>{t('timer.open')}</span>
                <ExternalLink className="size-3.5" aria-hidden="true" />
              </ExternalAnchor>
            )}
          </div>
        )}
      </Card>

      <TodayCard />
    </aside>
  )
}
