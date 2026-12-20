import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useMemo, useState, type FormEvent } from 'react'
import { ApiError, getErrorMessage } from '../api/client'
import { defaultUserSettings, type Task } from '../api/phase1'
import {
  queryKeys,
  useActiveTasksQuery,
  useSessionsQuery,
  useSettingsQuery,
  useTrimSessionMutation,
  useUpdateSessionMutation,
} from '../api/queries'
import type { SessionResponse, UpdateSessionRequest } from '../api/timer'
import { formatTimeInTimeZone } from '../lib/date'
import { useNotice } from '../shell/NoticeContext'
import { Button } from '../ui/Button'
import { Sheet } from '../ui/Sheet'
import { TextField } from '../ui/TextField'
import { useTimer, useTimerCommands, type CompletedSessionPrompt } from './TimerProvider'
import { t } from '../i18n'

const RATING_VALUES = [1, 2, 3, 4, 5] as const
const MAX_DISTRACTIONS = 99

function formatBreakDuration(seconds: number): string {
  const mins = Math.floor(seconds / 60)
  const rem = seconds % 60
  return rem === 0
    ? t('complete.breakDuration', { minutes: mins })
    : t('complete.breakDurationSeconds', { minutes: mins, seconds: rem })
}

function toNullable(value: string): string | null {
  const trimmed = value.trim()
  return trimmed ? trimmed : null
}

function findCachedTask(
  queryClient: ReturnType<typeof useQueryClient>,
  taskId: string | null,
): Task | null {
  if (!taskId) return null
  const lists = queryClient.getQueriesData<Task[]>({ queryKey: queryKeys.allTasks })
  for (const [, tasks] of lists) {
    const found = tasks?.find((task) => task.id === taskId)
    if (found) return found
  }
  return null
}

function findCachedSession(
  queryClient: ReturnType<typeof useQueryClient>,
  sessionId: string,
): SessionResponse | null {
  const lists = queryClient.getQueriesData<SessionResponse[]>({ queryKey: queryKeys.allSessions })
  for (const [, sessions] of lists) {
    const found = sessions?.find((session) => session.id === sessionId)
    if (found) return found
  }
  return null
}

function SessionCompleteContent({
  prompt,
  onClose,
}: {
  prompt: CompletedSessionPrompt
  onClose: () => void
}) {
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()
  const { snapshot } = useTimer()
  const commands = useTimerCommands()
  const settingsQuery = useSettingsQuery()
  const updateSession = useUpdateSessionMutation()
  const trimSession = useTrimSessionMutation()

  const windowRange = useMemo(() => {
    const now = Date.now()
    const defaultFrom = now - 24 * 60 * 60 * 1000
    const defaultTo = now + 60 * 60 * 1000
    const parsedStart = prompt.startedAtHint ? Date.parse(prompt.startedAtHint) : Number.NaN
    if (!Number.isNaN(parsedStart)) {
      return {
        from: new Date(Math.min(defaultFrom, parsedStart - 60 * 60 * 1000)).toISOString(),
        to: new Date(Math.max(defaultTo, parsedStart + 24 * 60 * 60 * 1000)).toISOString(),
      }
    }
    return {
      from: new Date(defaultFrom).toISOString(),
      to: new Date(defaultTo).toISOString(),
    }
  }, [prompt.startedAtHint])

  const recentSessions = useSessionsQuery(windowRange.from, windowRange.to, true)

  const session = useMemo(() => {
    const fromQuery = recentSessions.data?.find((item) => item.id === prompt.sessionId)
    if (fromQuery) return fromQuery
    return findCachedSession(queryClient, prompt.sessionId)
  }, [recentSessions.data, queryClient, prompt.sessionId])

  // Wait for the authoritative session before resolving the last segment's task.
  const authoritativeTaskId = session
    ? (session.segments.length > 0 ? session.segments[session.segments.length - 1]?.taskId ?? null : null)
    : null

  const taskIdForLookup = authoritativeTaskId ?? (prompt.wasFiveMinuteStart ? prompt.taskIdHint : null)
  const activeTasksQuery = useActiveTasksQuery(Boolean(taskIdForLookup))
  const task = useMemo(() => {
    if (!taskIdForLookup) return null
    const fromActive = activeTasksQuery.data?.find((item) => item.id === taskIdForLookup)
    if (fromActive) return fromActive
    return findCachedTask(queryClient, taskIdForLookup)
  }, [taskIdForLookup, activeTasksQuery.data, queryClient])

  const authoritativeTask = authoritativeTaskId ? task : null

  const resolvedNote = session ? (session.resumeNote ?? authoritativeTask?.resumeNote ?? '') : ''
  const resolvedLink = session ? (session.returnLink ?? authoritativeTask?.returnLink ?? '') : ''
  const resolvedRating = session?.rating ?? null
  const resolvedDistractions = session?.distractions ?? (prompt.distractionsHint > 0 ? prompt.distractionsHint : null)

  const [resumeNote, setResumeNote] = useState(resolvedNote)
  const [returnLink, setReturnLink] = useState(resolvedLink)
  const [rating, setRating] = useState<number | null>(resolvedRating)
  const [distractions, setDistractions] = useState<number | null>(resolvedDistractions)
  const [noteTouched, setNoteTouched] = useState(false)
  const [linkTouched, setLinkTouched] = useState(false)
  const [ratingTouched, setRatingTouched] = useState(false)
  const [distractionsTouched, setDistractionsTouched] = useState(false)
  const [baseVersion, setBaseVersion] = useState<number | null>(() => session?.version ?? null)
  const [conflictDetected, setConflictDetected] = useState(false)
  const [trimmedPendingSync, setTrimmedPendingSync] = useState(false)
  const [saved, setSaved] = useState(false)

  const hasDraft = noteTouched || linkTouched || ratingTouched || distractionsTouched

  useEffect(() => {
    if (!session) return
    if (baseVersion === null) {
      setBaseVersion(session.version)
      return
    }
    if (trimmedPendingSync && session.version !== baseVersion) {
      setBaseVersion(session.version)
      setTrimmedPendingSync(false)
      return
    }
    if (!hasDraft && !conflictDetected && session.version !== baseVersion) {
      setBaseVersion(session.version)
    }
  }, [session, baseVersion, hasDraft, conflictDetected, trimmedPendingSync])

  // If trimming left less than one minute, the server deleted the session; close the sheet cleanly.
  useEffect(() => {
    if (trimmedPendingSync && !session && recentSessions.isSuccess && !recentSessions.isFetching) {
      onClose()
    }
  }, [trimmedPendingSync, session, recentSessions.isSuccess, recentSessions.isFetching, onClose])

  // Keep untouched fields synchronized with authoritative values even when empty.
  useEffect(() => {
    if (!session) return
    if (!noteTouched) {
      setResumeNote(resolvedNote)
    }
  }, [session, resolvedNote, noteTouched])

  useEffect(() => {
    if (!session) return
    if (!linkTouched) {
      setReturnLink(resolvedLink)
    }
  }, [session, resolvedLink, linkTouched])

  useEffect(() => {
    if (!session) return
    if (!ratingTouched) {
      setRating(resolvedRating)
    }
  }, [session, resolvedRating, ratingTouched])

  useEffect(() => {
    if (!session) return
    if (!distractionsTouched) {
      setDistractions(resolvedDistractions)
    }
  }, [session, resolvedDistractions, distractionsTouched])

  const hasVersionDrift = Boolean(
    session
    && baseVersion !== null
    && session.version !== baseVersion
    && !trimmedPendingSync
    && (hasDraft || conflictDetected),
  )
  const hasUnreconciledConflict = conflictDetected || hasVersionDrift

  const settings = settingsQuery.data ?? defaultUserSettings
  const suggestedBreak = snapshot?.status === 'IDLE' && snapshot.suggestedNextPhase !== 'FOCUS'
    ? snapshot.suggestedNextPhase
    : null

  const isFiveMinuteSession = Boolean(
    prompt.wasFiveMinuteStart
    || (session && session.outcome === 'COMPLETED' && session.focusedSeconds === 300),
  )
  const continueTaskId = authoritativeTaskId ?? prompt.taskIdHint
  const continueFocusMinutes = task?.focusMinutes ?? settings.focusMinutes
  const canStartFollowUp = snapshot?.status === 'IDLE'

  function handleLoadLatestServerVersion() {
    if (!session) return
    setResumeNote(session.resumeNote ?? '')
    setReturnLink(session.returnLink ?? '')
    setRating(session.rating ?? null)
    setDistractions(session.distractions ?? null)
    setNoteTouched(false)
    setLinkTouched(false)
    setRatingTouched(false)
    setDistractionsTouched(false)
    setBaseVersion(session.version)
    setConflictDetected(false)
    updateSession.reset()
  }

  function handleKeepDraftOnLatestVersion() {
    if (!session) return
    setBaseVersion(session.version)
    setConflictDetected(false)
    updateSession.reset()
  }

  function handleTrim() {
    if (!session || trimSession.isPending) return
    trimSession.mutate(
      { id: session.id, version: session.version },
      {
        onSuccess: () => {
          setTrimmedPendingSync(true)
          showNotice(t('complete.trimmed'))
        },
      },
    )
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!session || baseVersion === null || hasUnreconciledConflict || updateSession.isPending) {
      return
    }

    const patch: UpdateSessionRequest = {
      resumeNote: toNullable(resumeNote),
      returnLink: toNullable(returnLink),
    }
    if (ratingTouched || rating !== null) {
      patch.rating = rating
    }
    if (
      distractionsTouched
      || prompt.distractionsHint > 0
      || session.distractions !== null
    ) {
      patch.distractions = distractions
    }

    updateSession.mutate(
      {
        id: prompt.sessionId,
        version: baseVersion,
        patch,
      },
      {
        onSuccess: () => {
          if (suggestedBreak || (isFiveMinuteSession && canStartFollowUp)) {
            setSaved(true)
          } else {
            showNotice(t('complete.noteSaved'))
            onClose()
          }
        },
        onError: (error) => {
          if (error instanceof ApiError && error.status === 409) {
            setConflictDetected(true)
          }
        },
      },
    )
  }

  async function handleContinueFocus() {
    const result = await commands.start({
      phase: 'FOCUS',
      durationSeconds: continueFocusMinutes * 60,
      taskId: continueTaskId,
    })
    if (result) {
      onClose()
    }
  }

  const suggestedBreakSeconds = snapshot?.suggestedBreakSeconds
    ?? (suggestedBreak === 'LONG_BREAK'
      ? settings.longBreakMinutes * 60
      : settings.shortBreakMinutes * 60)

  async function handleStartSuggestedBreak() {
    if (!suggestedBreak) {
      onClose()
      return
    }
    const result = await commands.start({
      phase: suggestedBreak,
      durationSeconds: suggestedBreakSeconds,
    })
    if (result) {
      onClose()
    }
  }

  if (saved && (suggestedBreak || (isFiveMinuteSession && canStartFollowUp))) {
    const isLongBreak = suggestedBreak === 'LONG_BREAK'
    const breakLabel = isLongBreak ? t('timer.startLongBreak') : t('timer.startShortBreak')

    return (
      <div className="space-y-5">
        <p className="text-[1rem] text-ink">
          {isFiveMinuteSession
            ? t('complete.noteSavedContinue')
            : t('complete.noteSavedBreak')}
        </p>
        {suggestedBreak && (
          <p className="duration-num text-[0.875rem] text-eosin">
            {isLongBreak ? t('timer.longBreak') : t('timer.shortBreak')} · {formatBreakDuration(suggestedBreakSeconds)}
          </p>
        )}
        <div className="flex flex-wrap items-center gap-2 pt-1">
          {isFiveMinuteSession && canStartFollowUp && (
            <Button
              variant="primary"
              disabled={commands.isPending}
              onClick={() => {
                void handleContinueFocus()
              }}
            >
              {t('timer.resume')}
            </Button>
          )}
          {suggestedBreak && (
            <Button
              variant={isFiveMinuteSession ? undefined : 'primary'}
              disabled={commands.isPending}
              onClick={() => {
                void handleStartSuggestedBreak()
              }}
            >
              {breakLabel}
            </Button>
          )}
          <Button variant="ghost" onClick={onClose} disabled={commands.isPending}>
            {t('timer.skipBreak')}
          </Button>
        </div>
      </div>
    )
  }

  const saveError = updateSession.error
    && !(updateSession.error instanceof ApiError && updateSession.error.status === 409)
    ? getErrorMessage(updateSession.error, t('complete.noteFailed'))
    : null

  const trimError = trimSession.error
    && !(trimSession.error instanceof ApiError && trimSession.error.status === 409)
    ? getErrorMessage(trimSession.error, t('complete.trimFailed'))
    : null

  const sessionLoadError = !session && recentSessions.isError
    ? getErrorMessage(recentSessions.error, t('complete.sessionLoadFailed'))
    : null

  const sessionNotFound = !session && recentSessions.isSuccess && !recentSessions.isFetching && !trimmedPendingSync

  const canSubmit = Boolean(
    session
    && baseVersion !== null
    && !hasUnreconciledConflict
    && !updateSession.isPending,
  )

  const showAttendanceCutoff = Boolean(
    session
    && session.outcome === 'AUTO_COMPLETED'
    && session.attendedUntil,
  )

  return (
    <form onSubmit={handleSubmit} className="space-y-4">
      {authoritativeTask && (
        <p className="text-[0.875rem] font-semibold text-ink-soft">{authoritativeTask.title}</p>
      )}

      {showAttendanceCutoff && session?.attendedUntil && (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-[8px] border border-line bg-ground px-3 py-2 text-[0.875rem] text-ink-soft">
          <span>
            {session.mode === 'FLOW'
              ? t('complete.flowCutoff', { time: formatTimeInTimeZone(session.attendedUntil, settings.timeZone) })
              : t('complete.deviceQuiet', { time: formatTimeInTimeZone(session.attendedUntil, settings.timeZone) })}
          </span>
          <button
            type="button"
            disabled={trimSession.isPending}
            onClick={handleTrim}
            className="font-semibold text-hema underline-offset-2 hover:underline disabled:opacity-55"
          >
            {trimSession.isPending ? t('complete.trimming') : t('complete.trim')}
          </button>
        </div>
      )}

      {trimError && <p role="alert" className="error">{trimError}</p>}

      {isFiveMinuteSession && canStartFollowUp && (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-[8px] border border-line bg-ground px-3 py-2.5 text-[0.875rem]">
          <span className="text-ink">
            {t('complete.starterDone', { minutes: continueFocusMinutes })}
          </span>
          <Button
            variant="primary"
            disabled={commands.isPending}
            onClick={() => {
              void handleContinueFocus()
            }}
          >
            {t('timer.resume')}
          </Button>
        </div>
      )}

      {!session && recentSessions.isPending && (
        <p role="status" className="muted">{t('complete.sessionLoading')}</p>
      )}

      {sessionLoadError && (
        <div role="alert" className="space-y-2">
          <p className="error">{sessionLoadError}</p>
          <Button onClick={() => { void recentSessions.refetch() }}>{t('common.retry')}</Button>
        </div>
      )}

      {sessionNotFound && (
        <div role="alert" className="space-y-2">
          <p className="error">{t('complete.sessionNotFound')}</p>
          <Button onClick={() => { void recentSessions.refetch() }}>{t('common.retry')}</Button>
        </div>
      )}

      {hasUnreconciledConflict && (
        <div
          role="alert"
          className="space-y-3 rounded-[8px] border border-line bg-ground p-3 text-[0.875rem]"
        >
          <p className="font-semibold text-ink">
            {t('complete.conflict')}
          </p>
          {session && session.version !== baseVersion && (
            <div className="space-y-1 text-ink-soft">
              <p>{t('complete.currentNote', { note: session.resumeNote ?? t('complete.empty') })}</p>
              {session.returnLink && <p>{t('complete.currentLink', { link: session.returnLink })}</p>}
            </div>
          )}
          <div className="flex flex-wrap gap-2">
            <Button
              disabled={!session || recentSessions.isFetching}
              onClick={handleLoadLatestServerVersion}
            >
              {t('complete.loadCurrent')}
            </Button>
            <Button
              variant="ghost"
              disabled={!session || recentSessions.isFetching}
              onClick={handleKeepDraftOnLatestVersion}
            >
              {t('complete.keepDraft')}
            </Button>
          </div>
        </div>
      )}

      <div className="space-y-2">
        <span className="block text-[0.875rem] font-semibold text-ink">{t('complete.howWasFocus')}</span>
        <div className="flex flex-wrap gap-2" role="group" aria-label={t('complete.howWasFocus')}>
          {RATING_VALUES.map((value) => {
            const selected = rating === value
            return (
              <button
                key={value}
                type="button"
                aria-pressed={selected}
                disabled={updateSession.isPending}
                onClick={() => {
                  setRatingTouched(true)
                  setRating((prev) => (prev === value ? null : value))
                }}
                className={[
                  'button duration-num min-w-11 justify-center',
                  selected ? 'border-hema bg-hema/10 text-hema' : '',
                ].join(' ')}
              >
                {value}
              </button>
            )
          })}
        </div>
      </div>

      <div className="flex items-center justify-between gap-3 rounded-[8px] border border-line bg-ground px-3 py-2">
        <span className="text-[0.875rem] font-semibold text-ink">{t('complete.distractions')}</span>
        <div className="flex items-center gap-2">
          <button
            type="button"
            aria-label={t('complete.decreaseDistractions')}
            disabled={updateSession.isPending || (distractions ?? 0) <= 0}
            onClick={() => {
              setDistractionsTouched(true)
              setDistractions((prev) => Math.max(0, (prev ?? 0) - 1))
            }}
            className="button min-h-9 min-w-9 justify-center px-2"
          >
            −
          </button>
          <span className="duration-num min-w-8 text-center text-[0.9375rem] font-semibold text-ink">
            {distractions ?? 0}
          </span>
          <button
            type="button"
            aria-label={t('complete.increaseDistractions')}
            disabled={updateSession.isPending || (distractions ?? 0) >= MAX_DISTRACTIONS}
            onClick={() => {
              setDistractionsTouched(true)
              setDistractions((prev) => Math.min(MAX_DISTRACTIONS, (prev ?? 0) + 1))
            }}
            className="button min-h-9 min-w-9 justify-center px-2"
          >
            +
          </button>
        </div>
      </div>

      <div>
        <label htmlFor="session-complete-resume-note">{t('timer.resumeNote')}</label>
        <textarea
          id="session-complete-resume-note"
          rows={3}
          placeholder={t('complete.resumePlaceholder')}
          value={resumeNote}
          onChange={(event) => {
            setNoteTouched(true)
            setResumeNote(event.target.value)
          }}
        />
      </div>

      <TextField
        id="session-complete-return-link"
        label={t('complete.returnLink')}
        inputMode="url"
        placeholder="https://…"
        value={returnLink}
        onChange={(event) => {
          setLinkTouched(true)
          setReturnLink(event.target.value)
        }}
      />

      {saveError && <p role="alert" className="error">{saveError}</p>}

      <div className="flex flex-wrap items-center justify-end gap-2 pt-2">
        <Button variant="ghost" onClick={onClose} disabled={updateSession.isPending}>
          {t('complete.skip')}
        </Button>
        <Button variant="primary" type="submit" disabled={!canSubmit}>
          {updateSession.isPending ? t('common.saving') : t('common.save')}
        </Button>
      </div>
    </form>
  )
}

export function SessionCompleteSheet({
  prompt,
  onClose,
}: {
  prompt: CompletedSessionPrompt | null
  onClose: () => void
}) {
  return (
    <Sheet open={prompt !== null} title={t('complete.title')} onClose={onClose}>
      {prompt && (
        <SessionCompleteContent
          key={prompt.sessionId}
          prompt={prompt}
          onClose={onClose}
        />
      )}
    </Sheet>
  )
}
