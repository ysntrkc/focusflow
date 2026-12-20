import { Pause, PictureInPicture2, Play } from 'lucide-react'
import { Link, useLocation } from 'react-router'
import { useActiveTasksQuery } from '../api/queries'
import { formatCountdown } from '../lib/date'
import { isNativeApp, toggleMini } from '../native'
import { isFlowFocus, modePhaseLabel } from './clock'
import { NowPanel } from './NowPanel'
import { phaseTone, toneText, toneWash } from './phaseTone'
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

export function TimerSlot({ variant }: TimerSlotProps) {
  const { pathname } = useLocation()
  const { snapshot, isOffline } = useTimer()
  const commands = useTimerCommands()
  const activeTasksQuery = useActiveTasksQuery(Boolean(snapshot?.taskId))

  // Avoid showing a duplicate timer when the full Focus page is active.
  if (pathname === '/focus') return null

  const isIdle = !snapshot || snapshot.status === 'IDLE'
  const isRunning = snapshot?.status === 'RUNNING'
  const isFlow = !isIdle && isFlowFocus(snapshot)

  const activeTask = snapshot?.taskId
    ? activeTasksQuery.data?.find((task) => task.id === snapshot.taskId) ?? null
    : null

  const tone = snapshot && !isIdle ? phaseTone(snapshot.phase, snapshot.mode) : 'hema'
  const washClass = !isIdle ? toneWash[tone] : 'timer-wash'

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
            className={`duration-num shrink-0 text-[1.125rem] font-semibold ${toneText[tone]}`}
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

  return <NowPanel />
}
