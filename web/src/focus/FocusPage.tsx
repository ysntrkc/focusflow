import { ExternalLink, Maximize2 } from 'lucide-react'
import { useEffect, useMemo, useState } from 'react'
import { useSearchParams } from 'react-router'
import { getErrorMessage } from '../api/client'
import { defaultUserSettings, type Task } from '../api/phase1'
import { useActiveTasksQuery, useSettingsQuery } from '../api/queries'
import type { TimerMode } from '../api/timer'
import { safeExternalHref } from '../lib/date'
import { useNotice } from '../shell/NoticeContext'
import { isFlowFocus, modePhaseLabel, phaseLabel } from '../timer/clock'
import { phaseTone, toneText, toneWash } from '../timer/phaseTone'
import { TIMER_CONFLICT_NOTICE, useTimer, useTimerCommands } from '../timer/TimerProvider'
import { Button } from '../ui/Button'
import { Dialog } from '../ui/Dialog'
import { ExternalAnchor } from '../ui/ExternalLink'
import { TextField } from '../ui/TextField'
import { FocusCountdown } from './FocusCountdown'
import { FullscreenFocus } from './FullscreenFocus'
import { useFocusFullscreen } from './useFocusFullscreen'
import { t } from '../i18n'

const STANDARD_PRESETS = [25, 50, 90] as const

function isKeyShortcutBlocked(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false
  if (
    target instanceof HTMLInputElement
    || target instanceof HTMLTextAreaElement
    || target instanceof HTMLSelectElement
    || target instanceof HTMLButtonElement
    || target instanceof HTMLAnchorElement
  ) {
    return true
  }
  if (target.isContentEditable) return true
  if (target.closest('[contenteditable="true"], button, a[href]')) return true
  return false
}

export function FocusPage() {
  const [searchParams] = useSearchParams()
  const urlTaskId = searchParams.get('task') ?? ''

  const { showNotice } = useNotice()
  const { snapshot, isOffline, distractions, isLoading, error, refetch } = useTimer()
  const commands = useTimerCommands()
  const settingsQuery = useSettingsQuery()
  const activeTasksQuery = useActiveTasksQuery()

  const settings = settingsQuery.data ?? defaultUserSettings
  const activeTasks = useMemo(() => activeTasksQuery.data ?? [], [activeTasksQuery.data])

  const [selectedTaskId, setSelectedTaskId] = useState(urlTaskId)
  const [customDuration, setCustomDuration] = useState<number | null>(null)
  const [selectedMode, setSelectedMode] = useState<TimerMode>('TIMED')
  const [intentOpen, setIntentOpen] = useState(false)
  const [intent, setIntent] = useState('')
  const [skippedBreakVersion, setSkippedBreakVersion] = useState<number | null>(null)
  const [discardTarget, setDiscardTarget] = useState<{
    sessionId: string | null
    version: number
  } | null>(null)

  useEffect(() => {
    if (urlTaskId) {
      setSelectedTaskId(urlTaskId)
      setCustomDuration(null)
    }
  }, [urlTaskId])

  const taskById = useMemo(() => {
    const map = new Map<string, Task>()
    for (const task of activeTasks) {
      map.set(task.id, task)
    }
    return map
  }, [activeTasks])

  const selectedTask = selectedTaskId ? taskById.get(selectedTaskId) ?? null : null
  const activeTask = snapshot?.taskId ? taskById.get(snapshot.taskId) ?? null : null

  const defaultFocusMinutes = selectedTask?.focusMinutes ?? settings.focusMinutes
  const selectedFocusMinutes = customDuration ?? defaultFocusMinutes

  const durationChips = useMemo(() => {
    const set = new Set<number>([settings.focusMinutes, ...STANDARD_PRESETS])
    if (selectedTask?.focusMinutes) {
      set.add(selectedTask.focusMinutes)
    }
    return Array.from(set).sort((a, b) => a - b)
  }, [settings.focusMinutes, selectedTask?.focusMinutes])

  const isIdle = snapshot?.status === 'IDLE'
  const isRunning = snapshot?.status === 'RUNNING'
  const isPaused = snapshot?.status === 'PAUSED'
  const isActive = isRunning || isPaused
  const isBreakPhase = snapshot ? snapshot.phase !== 'FOCUS' : false

  const hasSuggestedBreak = Boolean(
    snapshot && snapshot.status === 'IDLE' && snapshot.suggestedNextPhase !== 'FOCUS',
  )
  const offeringBreak = Boolean(
    hasSuggestedBreak && snapshot && skippedBreakVersion !== snapshot.version,
  )

  const {
    open: fullscreenOpen,
    enter: enterFullscreen,
    exit: exitFullscreen,
  } = useFocusFullscreen()

  // Fullscreen belongs to a running session; when it ends, hand the page back.
  useEffect(() => {
    if (!isActive && fullscreenOpen) exitFullscreen()
  }, [isActive, fullscreenOpen, exitFullscreen])

  // F toggles fullscreen during a session (same exclusions as Space).
  useEffect(() => {
    function handleKeyDown(event: KeyboardEvent) {
      if (event.repeat) return
      if (event.metaKey || event.ctrlKey || event.altKey || event.shiftKey) return
      if (event.key !== 'f' && event.key !== 'F') return
      if (isKeyShortcutBlocked(event.target)) return
      if (document.querySelector('dialog[open], [role="dialog"]')) return
      if (!isActive) return

      event.preventDefault()
      if (fullscreenOpen) {
        exitFullscreen()
      } else {
        enterFullscreen()
      }
    }

    window.addEventListener('keydown', handleKeyDown)
    return () => window.removeEventListener('keydown', handleKeyDown)
  }, [isActive, fullscreenOpen, enterFullscreen, exitFullscreen])

  // Space toggles pause/resume on FocusPage (not inside inputs/buttons/dialogs).
  useEffect(() => {
    function handleKeyDown(event: KeyboardEvent) {
      if (event.repeat) return
      if (event.metaKey || event.ctrlKey || event.altKey || event.shiftKey) return
      if (event.code !== 'Space' && event.key !== ' ') return
      if (isKeyShortcutBlocked(event.target)) return
      if (document.querySelector('dialog[open], [role="dialog"]')) return
      if (!snapshot || snapshot.status === 'IDLE' || commands.isPending) return

      event.preventDefault()
      if (snapshot.status === 'RUNNING') {
        void commands.pause()
      } else if (snapshot.status === 'PAUSED') {
        void commands.resume()
      }
    }

    window.addEventListener('keydown', handleKeyDown)
    return () => window.removeEventListener('keydown', handleKeyDown)
  }, [snapshot, commands])

  if (isLoading && !snapshot) {
    return (
      <div className="space-y-4">
        <h1>{t('timer.focus')}</h1>
        <p role="status" className="muted">{t('focus.loading')}</p>
      </div>
    )
  }

  if (error && !snapshot) {
    return (
      <div className="space-y-4">
        <h1>{t('timer.focus')}</h1>
        <div role="alert" className="space-y-3">
          <p className="error">
            {getErrorMessage(error, t('focus.loadFailed'))}
          </p>
          <Button onClick={() => { void refetch() }}>{t('common.retry')}</Button>
        </div>
      </div>
    )
  }

  if (!snapshot) return null

  const suggestedBreakSeconds = snapshot.suggestedBreakSeconds
    ?? (snapshot.suggestedNextPhase === 'LONG_BREAK'
      ? settings.longBreakMinutes * 60
      : settings.shortBreakMinutes * 60)
  const activeIsFlow = isActive && isFlowFocus(snapshot)
  const idleIsFlow = isIdle && !offeringBreak && selectedMode === 'FLOW'

  const displayPhaseText = isIdle
    ? offeringBreak
      ? phaseLabel(snapshot.suggestedNextPhase)
      : idleIsFlow
        ? t('timer.flow')
        : t('timer.focus')
    : isPaused
      ? t('timer.paused', { phase: modePhaseLabel(snapshot.phase, snapshot.mode) })
      : modePhaseLabel(snapshot.phase, snapshot.mode)

  const fallbackSeconds = offeringBreak
    ? suggestedBreakSeconds
    : idleIsFlow
      ? 0
      : selectedFocusMinutes * 60

  const activeTone = phaseTone(snapshot.phase, snapshot.mode)
  const washClass = isActive ? toneWash[activeTone] : 'timer-wash'

  const numeralColorClass = isActive
    ? toneText[activeTone]
    : offeringBreak
      ? toneText.sage
      : 'text-ink'

  async function handleStartFocus() {
    const result = selectedMode === 'FLOW'
      ? await commands.start({
          phase: 'FOCUS',
          mode: 'FLOW',
          taskId: selectedTaskId || null,
          intent: intent.trim() || null,
        })
      : await commands.start({
          phase: 'FOCUS',
          mode: 'TIMED',
          durationSeconds: selectedFocusMinutes * 60,
          taskId: selectedTaskId || null,
          intent: intent.trim() || null,
        })
    if (result) {
      setIntent('')
      setIntentOpen(false)
    }
  }

  async function handleStartSuggestedBreak() {
    if (!snapshot || snapshot.suggestedNextPhase === 'FOCUS') return
    await commands.start({
      phase: snapshot.suggestedNextPhase,
      durationSeconds: suggestedBreakSeconds,
    })
  }

  async function handleConfirmDiscard() {
    if (!discardTarget) return
    if (
      !snapshot
      || snapshot.status === 'IDLE'
      || snapshot.sessionId !== discardTarget.sessionId
      || snapshot.version !== discardTarget.version
    ) {
      setDiscardTarget(null)
      showNotice(TIMER_CONFLICT_NOTICE)
      return
    }
    const result = await commands.discard({
      expectedSessionId: discardTarget.sessionId,
      expectedVersion: discardTarget.version,
    })
    if (result) {
      setDiscardTarget(null)
    }
  }

  const noteTask = isActive && !isBreakPhase ? activeTask : isIdle && !offeringBreak ? selectedTask : null
  const noteReturnHref = safeExternalHref(noteTask?.returnLink)

  return (
    <div className="space-y-6">
      <header>
        <h1>{t('timer.focus')}</h1>
      </header>

      <section
        aria-label={t('timer.label')}
        className={`rounded-[16px] border border-line p-6 sm:p-8 ${washClass}`}
      >
        <div className="space-y-6">
          <div className="flex items-center justify-between gap-2">
            <p className="text-[1rem] font-semibold text-ink-soft">{displayPhaseText}</p>
            {isOffline && (
              <span className="rounded border border-line bg-surface px-2 py-0.5 text-[0.75rem] font-semibold text-ink-soft">
                {t('timer.offline')}
              </span>
            )}
          </div>

          <FocusCountdown
            isActive={isActive}
            isFlow={activeIsFlow || idleIsFlow}
            fallbackSeconds={fallbackSeconds}
            className={`timer-hero-num select-none ${numeralColorClass}`}
          />

          {isIdle && offeringBreak && (
            <div className="space-y-4 pt-2">
              <p className="muted">
                {t('focus.breakOffer')}
              </p>
              <div className="flex flex-wrap items-center gap-3">
                <Button
                  variant="primary"
                  disabled={commands.isPending}
                  onClick={() => { void handleStartSuggestedBreak() }}
                >
                  {snapshot.suggestedNextPhase === 'LONG_BREAK'
                    ? t('timer.startLongBreak')
                    : t('timer.startShortBreak')}
                </Button>
                <Button
                  variant="ghost"
                  disabled={commands.isPending}
                  onClick={() => setSkippedBreakVersion(snapshot.version)}
                >
                  {t('timer.skipBreak')}
                </Button>
              </div>
            </div>
          )}

          {isIdle && !offeringBreak && (
            <div className="space-y-5 pt-2">
              <div>
                <label htmlFor="focus-task-picker">{t('timer.task')}</label>
                <select
                  id="focus-task-picker"
                  value={selectedTaskId}
                  onChange={(event) => {
                    setSelectedTaskId(event.target.value)
                    setCustomDuration(null)
                  }}
                  disabled={commands.isPending}
                >
                  <option value="">{t('focus.noTask')}</option>
                  {activeTasks.map((task) => (
                    <option key={task.id} value={task.id}>
                      {task.title}
                    </option>
                  ))}
                </select>
              </div>

              <div className="space-y-2">
                <span className="block text-[0.875rem] font-semibold text-ink">{t('focus.duration')}</span>
                <div className="flex flex-wrap gap-2" role="group" aria-label={t('focus.durationOptions')}>
                  {durationChips.map((minutes) => {
                    const active = selectedMode === 'TIMED' && selectedFocusMinutes === minutes
                    return (
                      <button
                        key={minutes}
                        type="button"
                        aria-pressed={active}
                        disabled={commands.isPending}
                        onClick={() => {
                          setSelectedMode('TIMED')
                          setCustomDuration(minutes)
                        }}
                        className={[
                          'button duration-num',
                          active ? 'border-hema bg-hema/10 text-hema' : '',
                        ].join(' ')}
                      >
                        {t('timer.minutes', { minutes })}
                      </button>
                    )
                  })}
                  <button
                    type="button"
                    aria-pressed={selectedMode === 'FLOW'}
                    disabled={commands.isPending}
                    onClick={() => setSelectedMode('FLOW')}
                    className={[
                      'button',
                      selectedMode === 'FLOW' ? 'border-hema bg-hema/10 text-hema' : '',
                    ].join(' ')}
                  >
                    {t('timer.flow')}
                  </button>
                </div>
              </div>

              <div>
                {!intentOpen ? (
                  <Button
                    variant="ghost"
                    className="px-0"
                    onClick={() => setIntentOpen(true)}
                  >
                    {t('focus.intent')}
                  </Button>
                ) : (
                  <TextField
                    id="focus-intent"
                    label={t('focus.intent')}
                    placeholder={t('focus.intentPlaceholder')}
                    value={intent}
                    onChange={(event) => setIntent(event.target.value)}
                    disabled={commands.isPending}
                  />
                )}
              </div>

              <div className="pt-1">
                <Button
                  variant="primary"
                  disabled={commands.isPending}
                  onClick={() => { void handleStartFocus() }}
                >
                  {t('timer.startFocus')}
                </Button>
              </div>
            </div>
          )}

          {isActive && (
            <div className="space-y-5 pt-2">
              {!isBreakPhase && (
                <div>
                  <label htmlFor="active-focus-task">{t('timer.task')}</label>
                  <select
                    id="active-focus-task"
                    value={snapshot.taskId ?? ''}
                    onChange={(event) => {
                      const nextId = event.target.value || null
                      void commands.switchTask(nextId)
                    }}
                    disabled={commands.isPending}
                  >
                    <option value="">{t('timer.freeFocus')}</option>
                    {activeTasks.map((task) => (
                      <option key={task.id} value={task.id}>
                        {task.title}
                      </option>
                    ))}
                  </select>
                </div>
              )}

              <div className="flex flex-wrap items-center gap-2.5">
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

                {!activeIsFlow && (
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
                    <Button
                      variant="ghost"
                      disabled={commands.isPending}
                      onClick={() =>
                        setDiscardTarget({
                          sessionId: snapshot.sessionId,
                          version: snapshot.version,
                        })
                      }
                    >
                      {t('common.cancel')}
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

                <Button
                  variant="ghost"
                  onClick={enterFullscreen}
                  title={t('focus.fullscreenTitle')}
                  className="inline-flex items-center gap-1.5"
                >
                  <Maximize2 className="h-4 w-4" aria-hidden="true" />
                  <span>{t('focus.fullscreen')}</span>
                </Button>
              </div>
            </div>
          )}
        </div>
      </section>

      {noteTask && (noteTask.resumeNote || noteReturnHref) && (
        <section
          aria-label={t('timer.resumeNote')}
          className="space-y-1.5 border-l-2 border-line pl-4"
        >
          <p className="text-[0.875rem] font-semibold text-ink-soft">{t('timer.resumeNote')}</p>
          {noteTask.resumeNote && (
            <p className="text-[1rem] text-ink">{noteTask.resumeNote}</p>
          )}
          {noteReturnHref && (
            <p>
              <ExternalAnchor
                href={noteReturnHref}
                className="inline-flex items-center gap-1.5 text-[0.875rem] font-semibold text-hema"
              >
                <span>{t('timer.open')}</span>
                <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
              </ExternalAnchor>
            </p>
          )}
        </section>
      )}

      {fullscreenOpen && isActive && (
        <FullscreenFocus
          phaseText={displayPhaseText}
          taskTitle={isBreakPhase ? null : activeTask?.title ?? null}
          isFlow={activeIsFlow}
          isRunning={isRunning}
          isPaused={isPaused}
          isBreakPhase={isBreakPhase}
          distractions={distractions}
          pending={commands.isPending}
          numeralColorClass={numeralColorClass}
          washClass={washClass}
          onPause={() => { void commands.pause() }}
          onResume={() => { void commands.resume() }}
          onDistracted={() => commands.incrementDistractions()}
          onFinish={() => { void commands.finish() }}
          onSkipBreak={() => { void commands.discard() }}
          onExit={exitFullscreen}
        />
      )}

      <Dialog
        open={discardTarget !== null}
        title={t('focus.discardTitle')}
        onClose={() => setDiscardTarget(null)}
      >
        <div className="space-y-5">
          <p className="text-[1rem] text-ink">
            {t('focus.discardBody')}
          </p>
          <div className="flex flex-wrap items-center justify-end gap-2">
            <Button
              variant="ghost"
              onClick={() => setDiscardTarget(null)}
              disabled={commands.isPending}
            >
              {t('timer.resume')}
            </Button>
            <Button
              variant="danger"
              disabled={commands.isPending}
              onClick={() => { void handleConfirmDiscard() }}
            >
              {t('focus.discardConfirm')}
            </Button>
          </div>
        </div>
      </Dialog>
    </div>
  )
}
