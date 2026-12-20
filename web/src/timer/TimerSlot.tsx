import { ExternalLink, Pause, PictureInPicture2, Play } from 'lucide-react'
import { Link, useLocation } from 'react-router'
import { defaultUserSettings } from '../api/phase1'
import { useActiveTasksQuery, useSettingsQuery } from '../api/queries'
import { formatCountdown, safeExternalHref } from '../lib/date'
import { isNativeApp, toggleMini } from '../native'
import { Button } from '../ui/Button'
import { ExternalAnchor } from '../ui/ExternalLink'
import { isFlowFocus, modePhaseLabel, phaseLabel } from './clock'
import { useRemaining, useTimer, useTimerCommands } from './TimerProvider'
import { t } from '../i18n'

export interface TimerSlotProps {
  variant: 'strip' | 'panel'
}

function StripCountdown({ isFlow, className }: { isFlow: boolean; className: string }) {
  const remainingSeconds = useRemaining()
  return (
    <span className={className}>
      {isFlow ? `↑ ${formatCountdown(remainingSeconds)}` : formatCountdown(remainingSeconds)}
    </span>
  )
}

function PanelCountdown({
  isIdle,
  isFlow,
  idleDisplaySeconds,
  className,
}: {
  isIdle: boolean
  isFlow: boolean
  idleDisplaySeconds: number
  className: string
}) {
  const remainingSeconds = useRemaining()
  const displaySeconds = isIdle ? idleDisplaySeconds : remainingSeconds
  return (
    <p className={className}>
      {!isIdle && isFlow ? `↑ ${formatCountdown(displaySeconds)}` : formatCountdown(displaySeconds)}
    </p>
  )
}

export function TimerSlot({ variant }: TimerSlotProps) {
  const { pathname } = useLocation()
  const { snapshot, isOffline, distractions } = useTimer()
  const commands = useTimerCommands()
  const settingsQuery = useSettingsQuery()
  const activeTasksQuery = useActiveTasksQuery(Boolean(snapshot?.taskId))

  // Avoid showing a duplicate timer when the full Focus page is active.
  if (pathname === '/focus') return null

  const settings = settingsQuery.data ?? defaultUserSettings
  const isIdle = !snapshot || snapshot.status === 'IDLE'
  const isRunning = snapshot?.status === 'RUNNING'
  const isPaused = snapshot?.status === 'PAUSED'
  const isBreakPhase = snapshot ? snapshot.phase !== 'FOCUS' : false
  const isFlow = !isIdle && isFlowFocus(snapshot)

  const activeTask = snapshot?.taskId
    ? activeTasksQuery.data?.find((task) => task.id === snapshot.taskId) ?? null
    : null

  const washClass = !isIdle
    ? isBreakPhase
      ? 'timer-wash timer-wash-break'
      : 'timer-wash timer-wash-focus'
    : 'timer-wash'

  if (variant === 'strip') {
    if (isIdle || !snapshot) return null

    const stripLabel = activeTask?.title ?? modePhaseLabel(snapshot.phase, snapshot.mode)

    return (
      <div
        aria-label={t('timer.active')}
        className={`flex items-center justify-between gap-3 border-b border-line px-4 py-1.5 ${washClass}`}
      >
        <Link
          to="/focus"
          className="flex min-h-11 min-w-0 flex-1 items-center gap-3 text-ink no-underline"
        >
          <StripCountdown
            isFlow={isFlow}
            className={`duration-num shrink-0 text-[1.125rem] font-semibold ${isBreakPhase ? 'text-eosin' : 'text-hema'}`}
          />
          <span className="truncate text-[0.875rem] font-semibold text-ink">
            {stripLabel}
          </span>
          {isOffline && (
            <span className="shrink-0 rounded border border-line bg-surface px-1.5 py-0.5 text-[0.75rem] font-semibold text-ink-soft">
              {t('timer.offline')}
            </span>
          )}
        </Link>

        <div className="flex shrink-0 items-center gap-1.5">
          {isNativeApp() && (
            <button
              type="button"
              aria-label={t('timer.mini')}
              onClick={() => { void toggleMini().catch(() => undefined) }}
              className="inline-flex min-h-11 min-w-11 shrink-0 items-center justify-center rounded-[8px] border border-line bg-surface text-ink-soft hover:border-ink-soft hover:text-ink"
            >
              <PictureInPicture2 className="h-4 w-4" aria-hidden="true" />
            </button>
          )}
          <button
            type="button"
            aria-label={isRunning ? t('timer.pause') : t('timer.resume')}
            disabled={commands.isPending}
            onClick={() => {
              if (isRunning) {
                void commands.pause()
              } else {
                void commands.resume()
              }
            }}
            className="inline-flex min-h-11 min-w-11 shrink-0 items-center justify-center rounded-[8px] border border-line bg-surface text-ink hover:border-ink-soft disabled:opacity-55"
          >
            {isRunning ? (
              <Pause className="h-4 w-4" aria-hidden="true" />
            ) : (
              <Play className="h-4 w-4" aria-hidden="true" />
            )}
          </button>
        </div>
      </div>
    )
  }

  const returnHref = safeExternalHref(activeTask?.returnLink)
  const suggestedNextPhase = snapshot?.suggestedNextPhase ?? 'FOCUS'
  const suggestedBreakSeconds = snapshot?.suggestedBreakSeconds
    ?? (suggestedNextPhase === 'LONG_BREAK'
      ? settings.longBreakMinutes * 60
      : settings.shortBreakMinutes * 60)

  const idleDisplaySeconds = suggestedNextPhase === 'FOCUS'
    ? settings.focusMinutes * 60
    : suggestedBreakSeconds

  const panelPhaseText = isIdle
    ? phaseLabel(suggestedNextPhase)
    : isPaused
      ? t('timer.paused', { phase: modePhaseLabel(snapshot.phase, snapshot.mode) })
      : modePhaseLabel(snapshot.phase, snapshot.mode)

  const numeralColorClass = !isIdle
    ? isBreakPhase
      ? 'text-eosin'
      : 'text-hema'
    : suggestedNextPhase !== 'FOCUS'
      ? 'text-eosin'
      : 'text-ink'

  return (
    <aside
      aria-label={t('timer.label')}
      className="sticky top-0 h-dvh w-72 shrink-0 overflow-y-auto border-l border-line bg-ground p-6"
    >
      <div className={`space-y-5 rounded-[16px] border border-line p-6 ${washClass}`}>
        <div className="space-y-2">
          <div className="flex items-center justify-between gap-2">
            <p className="text-[0.875rem] font-semibold text-ink-soft">{panelPhaseText}</p>
            {isOffline && (
              <span className="rounded border border-line bg-surface px-1.5 py-0.5 text-[0.75rem] font-semibold text-ink-soft">
                {t('timer.offline')}
              </span>
            )}
          </div>
          <PanelCountdown
            isIdle={isIdle}
            isFlow={isFlow}
            idleDisplaySeconds={idleDisplaySeconds}
            className={`duration-num text-[2.75rem] font-normal leading-none ${numeralColorClass}`}
          />
          {!isIdle && !isBreakPhase && (
            <p className="text-[0.875rem] font-semibold text-ink">
              {activeTask?.title ?? (isFlow ? t('timer.flow') : t('timer.freeFocus'))}
            </p>
          )}
        </div>

        {isIdle && snapshot && (
          <div className="space-y-2">
            {suggestedNextPhase === 'FOCUS' ? (
              <Button
                variant="primary"
                className="w-full"
                disabled={commands.isPending}
                onClick={() => {
                  void commands.start({
                    phase: 'FOCUS',
                    durationSeconds: settings.focusMinutes * 60,
                  })
                }}
              >
                {t('timer.startFocus')}
              </Button>
            ) : (
              <Button
                variant="primary"
                className="w-full"
                disabled={commands.isPending}
                onClick={() => {
                  void commands.start({
                    phase: suggestedNextPhase,
                    durationSeconds: suggestedBreakSeconds,
                  })
                }}
              >
                {suggestedNextPhase === 'LONG_BREAK' ? t('timer.startLongBreak') : t('timer.startShortBreak')}
              </Button>
            )}
            <Link to="/focus" className="button button-ghost w-full">
              {t('timer.focusPage')}
            </Link>
            {isNativeApp() && (
              <Button
                variant="ghost"
                className="w-full"
                onClick={() => { void toggleMini().catch(() => undefined) }}
              >
                <PictureInPicture2 className="h-4 w-4" aria-hidden="true" />
                <span>{t('timer.mini')}</span>
              </Button>
            )}
          </div>
        )}

        {!isIdle && snapshot && (
          <div className="flex flex-wrap items-center gap-2">
            {isRunning && (
              <Button
                variant="primary"
                disabled={commands.isPending}
                onClick={() => { void commands.pause() }}
              >
                {t('timer.pause')}
              </Button>
            )}
            {isPaused && (
              <Button
                variant="primary"
                disabled={commands.isPending}
                onClick={() => { void commands.resume() }}
              >
                {t('timer.resume')}
              </Button>
            )}
            {!isFlow && (
              <Button
                disabled={commands.isPending}
                onClick={() => { void commands.extend(300) }}
              >
                {t('timer.plusFive')}
              </Button>
            )}
            {!isBreakPhase ? (
              <>
                <Button
                  disabled={commands.isPending}
                  onClick={() => commands.incrementDistractions()}
                >
                  {distractions > 0 ? t('timer.distractedCount', { count: distractions }) : t('timer.distracted')}
                </Button>
                <Button
                  disabled={commands.isPending}
                  onClick={() => { void commands.finish() }}
                >
                  {t('timer.finish')}
                </Button>
              </>
            ) : (
              <Button
                variant="ghost"
                disabled={commands.isPending}
                onClick={() => { void commands.discard() }}
              >
                {t('timer.skipBreak')}
              </Button>
            )}
            {isNativeApp() && (
              <Button
                variant="ghost"
                onClick={() => { void toggleMini().catch(() => undefined) }}
              >
                <PictureInPicture2 className="h-4 w-4" aria-hidden="true" />
                <span>{t('timer.mini')}</span>
              </Button>
            )}
          </div>
        )}

        {!isIdle && !isBreakPhase && activeTask && (activeTask.resumeNote || returnHref) && (
          <div className="space-y-1.5 border-t border-line pt-4">
            <p className="text-[0.875rem] font-semibold text-ink-soft">{t('timer.resumeNote')}</p>
            {activeTask.resumeNote && (
              <p className="text-[0.875rem] text-ink">{activeTask.resumeNote}</p>
            )}
            {returnHref && (
              <p>
                <ExternalAnchor
                  href={returnHref}
                  className="inline-flex items-center gap-1.5 text-[0.875rem] font-semibold text-hema"
                >
                  <span>{t('timer.open')}</span>
                  <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
                </ExternalAnchor>
              </p>
            )}
          </div>
        )}
      </div>
    </aside>
  )
}
