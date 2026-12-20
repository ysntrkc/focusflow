import { Minimize2, X } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { useNotice } from '../shell/NoticeContext'
import { Button } from '../ui/Button'
import { FocusCountdown } from './FocusCountdown'
import { t } from '../i18n'

const CONTROLS_IDLE_MS = 3000

export interface FullscreenFocusProps {
  phaseText: string
  taskTitle: string | null
  isFlow: boolean
  isRunning: boolean
  isPaused: boolean
  isBreakPhase: boolean
  distractions: number
  pending: boolean
  numeralColorClass: string
  washClass: string
  onPause: () => void
  onResume: () => void
  onDistracted: () => void
  onFinish: () => void
  onSkipBreak: () => void
  onExit: () => void
}

/**
 * The fullscreen focus view: the clock in the middle, the task in the top-left corner and the
 * controls in the bottom-right one. The controls fade out after a few still seconds and come back
 * on any mouse move, key press or keyboard focus.
 */
export function FullscreenFocus({
  phaseText,
  taskTitle,
  isFlow,
  isRunning,
  isPaused,
  isBreakPhase,
  distractions,
  pending,
  numeralColorClass,
  washClass,
  onPause,
  onResume,
  onDistracted,
  onFinish,
  onSkipBreak,
  onExit,
}: FullscreenFocusProps) {
  const rootRef = useRef<HTMLElement>(null)
  const [controlsVisible, setControlsVisible] = useState(true)
  // The page's own notice sits under this view, so timer errors are repeated here.
  const { notice, clearNotice } = useNotice()

  useEffect(() => {
    rootRef.current?.focus()
  }, [])

  useEffect(() => {
    let timer = window.setTimeout(() => setControlsVisible(false), CONTROLS_IDLE_MS)
    function wake() {
      setControlsVisible(true)
      window.clearTimeout(timer)
      timer = window.setTimeout(() => setControlsVisible(false), CONTROLS_IDLE_MS)
    }
    window.addEventListener('pointermove', wake)
    window.addEventListener('pointerdown', wake)
    window.addEventListener('keydown', wake)
    return () => {
      window.clearTimeout(timer)
      window.removeEventListener('pointermove', wake)
      window.removeEventListener('pointerdown', wake)
      window.removeEventListener('keydown', wake)
    }
  }, [])

  // Keep Tab inside this view: the covered page stays in the DOM but must not take focus.
  useEffect(() => {
    function handleKeyDown(event: KeyboardEvent) {
      if (event.key !== 'Tab') return
      const root = rootRef.current
      if (!root || document.querySelector('dialog[open], [role="dialog"]')) return
      const tabbables = Array.from(root.querySelectorAll<HTMLElement>('button:not([disabled])'))
      const first = tabbables[0]
      const last = tabbables[tabbables.length - 1]
      const active = document.activeElement
      const inside = active instanceof Node && root.contains(active)
      if (!first || !last) {
        event.preventDefault()
        root.focus()
      } else if (event.shiftKey && (!inside || active === first || active === root)) {
        event.preventDefault()
        last.focus()
      } else if (!event.shiftKey && (!inside || active === last)) {
        event.preventDefault()
        first.focus()
      }
    }
    window.addEventListener('keydown', handleKeyDown)
    return () => window.removeEventListener('keydown', handleKeyDown)
  }, [])

  useEffect(() => {
    function handleKeyDown(event: KeyboardEvent) {
      if (event.key !== 'Escape') return
      if (document.querySelector('dialog[open], [role="dialog"]')) return
      event.preventDefault()
      onExit()
    }
    window.addEventListener('keydown', handleKeyDown)
    return () => window.removeEventListener('keydown', handleKeyDown)
  }, [onExit])

  const fadeClass = controlsVisible
    ? 'opacity-100'
    : 'opacity-0 focus-within:opacity-100'

  return createPortal(
    <section
      ref={rootRef}
      tabIndex={-1}
      aria-label={t('focus.fullscreenLabel')}
      className={`fixed inset-0 z-50 flex items-center justify-center outline-none ${washClass} ${controlsVisible ? '' : 'cursor-none'}`}
    >
      <div className="absolute left-6 top-6 max-w-[45vw] space-y-1 sm:left-10 sm:top-10">
        <p className="text-[0.875rem] font-semibold text-ink-soft">{phaseText}</p>
        {taskTitle && (
          <p className="truncate text-[1.25rem] font-semibold text-ink" title={taskTitle}>
            {taskTitle}
          </p>
        )}
      </div>

      {notice && (
        <div
          role="status"
          aria-live="polite"
          className="absolute left-1/2 top-6 flex max-w-[min(32rem,calc(100vw-2rem))] -translate-x-1/2 items-center gap-3 rounded-[8px] border border-line bg-surface px-4 py-2.5 text-[0.875rem] text-ink shadow sm:top-10"
        >
          <span>{notice}</span>
          <button
            type="button"
            onClick={clearNotice}
            aria-label={t('shell.dismissNotice')}
            className="inline-flex min-h-9 min-w-9 items-center justify-center rounded-[8px] text-ink-soft hover:text-ink"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>
      )}

      <div className={`absolute right-6 top-6 transition-opacity duration-300 sm:right-10 sm:top-10 ${fadeClass}`}>
        <button
          type="button"
          onClick={onExit}
          aria-label={t('focus.exitFullscreen')}
          title={t('focus.exitFullscreenTitle')}
          className="inline-flex min-h-11 min-w-11 items-center justify-center rounded-[8px] text-ink-soft hover:text-ink"
        >
          <Minimize2 className="h-5 w-5" aria-hidden="true" />
        </button>
      </div>

      <FocusCountdown
        isActive
        isFlow={isFlow}
        fallbackSeconds={0}
        className={`timer-hero-num timer-fullscreen-num select-none ${numeralColorClass}`}
      />

      <div
        role="group"
        aria-label={t('focus.controls')}
        className={`absolute bottom-6 right-6 flex flex-wrap items-center justify-end gap-2.5 transition-opacity duration-300 sm:bottom-10 sm:right-10 ${fadeClass}`}
      >
        {isRunning && (
          <Button variant="primary" disabled={pending} onClick={onPause}>
            {t('timer.pause')}
          </Button>
        )}
        {isPaused && (
          <Button variant="primary" disabled={pending} onClick={onResume}>
            {t('timer.resume')}
          </Button>
        )}
        {!isBreakPhase ? (
          <>
            <Button disabled={pending} onClick={onDistracted}>
              {distractions > 0 ? t('timer.distractedCount', { count: distractions }) : t('timer.distracted')}
            </Button>
            <Button disabled={pending} onClick={onFinish}>
              {t('timer.finish')}
            </Button>
          </>
        ) : (
          <Button variant="ghost" disabled={pending} onClick={onSkipBreak}>
            {t('timer.skipBreak')}
          </Button>
        )}
      </div>
    </section>,
    document.body,
  )
}
