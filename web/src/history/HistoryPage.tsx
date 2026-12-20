import { ExternalLink, Trash2 } from 'lucide-react'
import { useEffect, useMemo, useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { ApiError, getErrorMessage } from '../api/client'
import type { Project, Task } from '../api/phase1'
import {
  useAllTasksQuery,
  useDeleteRunMutation,
  useDeleteSessionMutation,
  useProjectsQuery,
  useResolveSessionMutation,
  useRunsQuery,
  useSessionsQuery,
  useTodayDate,
  useTrimSessionMutation,
  useWeekQuery,
} from '../api/queries'
import type { Run } from '../api/runs'
import type { SessionResponse } from '../api/timer'
import {
  dateKeyInTimeZone,
  formatCalendarDateHeading,
  formatFocusedSeconds,
  formatTimeInTimeZone,
  safeExternalHref,
  shiftCalendarDate,
  startOfDayInstantInTimeZone,
  weekStartDate,
} from '../lib/date'
import {
  DayTimelineBar,
  runDurationSeconds,
  runStatusColorClass,
  runStatusLabel,
  runStatusTextClass,
} from '../runs/DayTimelineBar'
import { RunEditSheet } from '../runs/RunEditSheet'
import { formatMetricValue } from '../runs/runNotifications'
import { totalSegmentsDurationMs } from '../timer/machine'
import { Button } from '../ui/Button'
import { Dialog } from '../ui/Dialog'
import { ExternalAnchor } from '../ui/ExternalLink'
import { ManualSessionSheet } from './ManualSessionSheet'
import { SessionEditSheet } from './SessionEditSheet'
import { WeeklyGoalBar } from './WeeklyGoalBar'
import { t } from '../i18n'

function resolveSessionTaskTitles(
  session: SessionResponse,
  taskById: Map<string, Task>,
): string {
  const seen = new Set<string>()
  const titles: string[] = []
  for (const segment of session.segments) {
    if (!segment.taskId || seen.has(segment.taskId)) continue
    seen.add(segment.taskId)
    const task = taskById.get(segment.taskId)
    titles.push(task ? task.title : t('history.deletedTask'))
  }
  return titles.length > 0 ? titles.join(' · ') : t('timer.freeFocus')
}

function formatSessionDuration(focusedSeconds: number): string {
  const formatted = formatFocusedSeconds(focusedSeconds)
  if (formatted) return formatted
  return t('common.minutesShort', { minutes: Math.max(1, Math.round(focusedSeconds / 60)) })
}

function sessionDisplaySeconds(session: SessionResponse): number {
  if (!session.overlaps) return session.focusedSeconds
  if (session.focusedSeconds > 0) return session.focusedSeconds
  return Math.max(0, Math.floor(totalSegmentsDurationMs(session.segments) / 1000))
}

export function HistoryPage() {
  const [searchParams, setSearchParams] = useSearchParams()
  const { date: todayDate, timeZone, isReady: dateReady, settings } = useTodayDate()
  const [editingSessionId, setEditingSessionId] = useState<string | null>(null)
  const [deletingSession, setDeletingSession] = useState<SessionResponse | null>(null)
  const [editingRunId, setEditingRunId] = useState<string | null>(null)
  const [deletingRun, setDeletingRun] = useState<Run | null>(null)
  const [addSheetOpen, setAddSheetOpen] = useState(false)
  const [nowMs] = useState(() => Date.now())

  useEffect(() => {
    if (searchParams.get('add') === '1' && dateReady) {
      setAddSheetOpen(true)
      const next = new URLSearchParams(searchParams)
      next.delete('add')
      setSearchParams(next, { replace: true })
    }
  }, [searchParams, setSearchParams, dateReady])

  const range = useMemo(() => {
    if (!dateReady || !timeZone || !todayDate) {
      return { from: '', to: '' }
    }
    const fromDate = shiftCalendarDate(todayDate, -13)
    const toDateExclusive = shiftCalendarDate(todayDate, 1)
    return {
      from: startOfDayInstantInTimeZone(fromDate, timeZone).toISOString(),
      to: startOfDayInstantInTimeZone(toDateExclusive, timeZone).toISOString(),
    }
  }, [dateReady, timeZone, todayDate])

  const week = useWeekQuery(weekStartDate(todayDate))
  const sessionsQuery = useSessionsQuery(range.from, range.to, dateReady)
  const runsQuery = useRunsQuery(range.from, range.to, dateReady)
  const tasksQuery = useAllTasksQuery()
  const projectsQuery = useProjectsQuery()
  const deleteSession = useDeleteSessionMutation()
  const deleteRun = useDeleteRunMutation()
  const trimSession = useTrimSessionMutation()
  const resolveSession = useResolveSessionMutation()

  const taskById = useMemo(() => {
    const map = new Map<string, Task>()
    for (const task of tasksQuery.data ?? []) {
      map.set(task.id, task)
    }
    return map
  }, [tasksQuery.data])

  const projectById = useMemo(() => {
    const map = new Map<string, Project>()
    for (const project of projectsQuery.data ?? []) {
      map.set(project.id, project)
    }
    return map
  }, [projectsQuery.data])

  const sessions = useMemo(() => sessionsQuery.data ?? [], [sessionsQuery.data])
  const runs = useMemo(() => runsQuery.data ?? [], [runsQuery.data])

  const dayGroups = useMemo(() => {
    if (!timeZone) return []
    const byDay = new Map<string, { sessions: SessionResponse[]; runs: Run[] }>()
    for (const session of sessions) {
      const dayKey = dateKeyInTimeZone(session.startedAt, timeZone)
      const entry = byDay.get(dayKey) ?? { sessions: [], runs: [] }
      entry.sessions.push(session)
      byDay.set(dayKey, entry)
    }
    for (const run of runs) {
      const dayKey = dateKeyInTimeZone(run.startedAt, timeZone)
      const entry = byDay.get(dayKey) ?? { sessions: [], runs: [] }
      entry.runs.push(run)
      byDay.set(dayKey, entry)
    }

    return Array.from(byDay.entries())
      .sort(([dayA], [dayB]) => dayB.localeCompare(dayA))
      .map(([day, entry]) => ({
        day,
        focusedSeconds: entry.sessions.reduce(
          (sum, session) => (session.overlaps ? sum : sum + session.focusedSeconds),
          0,
        ),
        sessions: [...entry.sessions].sort((a, b) => Date.parse(b.startedAt) - Date.parse(a.startedAt)),
        runs: [...entry.runs].sort((a, b) => Date.parse(b.startedAt) - Date.parse(a.startedAt)),
      }))
  }, [sessions, runs, timeZone])

  const editingSession = editingSessionId
    ? sessions.find((item) => item.id === editingSessionId) ?? null
    : null
  const editingRun = editingRunId
    ? runs.find((item) => item.id === editingRunId) ?? null
    : null

  const isLoading = settings.isPending || (dateReady && sessionsQuery.isPending)
  const loadError = settings.error ?? sessionsQuery.error

  function handleConfirmDelete() {
    if (!deletingSession || deleteSession.isPending) return
    deleteSession.mutate(
      { id: deletingSession.id, version: deletingSession.version },
      {
        onSuccess: () => {
          if (editingSessionId === deletingSession.id) {
            setEditingSessionId(null)
          }
          setDeletingSession(null)
        },
        onError: (error) => {
          if (error instanceof ApiError && error.status === 409) {
            setDeletingSession(null)
          }
        },
      },
    )
  }

  function handleConfirmDeleteRun() {
    if (!deletingRun || deleteRun.isPending) return
    deleteRun.mutate(
      { id: deletingRun.id, version: deletingRun.version },
      {
        onSuccess: () => {
          if (editingRunId === deletingRun.id) {
            setEditingRunId(null)
          }
          setDeletingRun(null)
        },
        onError: (error) => {
          if (error instanceof ApiError && error.status === 409) {
            setDeletingRun(null)
          }
        },
      },
    )
  }

  const deleteError = deleteSession.error
    && !(deleteSession.error instanceof ApiError && deleteSession.error.status === 409)
    ? getErrorMessage(deleteSession.error, t('history.deleteSessionFailed'))
    : null

  const deleteRunError = deleteRun.error
    && !(deleteRun.error instanceof ApiError && deleteRun.error.status === 409)
    ? getErrorMessage(deleteRun.error, t('history.deleteRunFailed'))
    : null

  const actionError = (trimSession.error
    && !(trimSession.error instanceof ApiError && trimSession.error.status === 409)
    ? getErrorMessage(trimSession.error, t('history.trimFailed'))
    : null)
    ?? (resolveSession.error
      && !(resolveSession.error instanceof ApiError && resolveSession.error.status === 409)
      ? getErrorMessage(resolveSession.error, t('history.overlapFailed'))
      : null)

  return (
    <div className="space-y-8">
      <header className="space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h1>{t('history.title')}</h1>
          {!isLoading && !loadError && dateReady && (
            <Button onClick={() => setAddSheetOpen(true)}>{t('history.addSession')}</Button>
          )}
        </div>
        <Link to="/week" className="inline-flex min-h-11 items-center font-semibold lg:min-h-9">
          {t('history.weekSummary')}
        </Link>
        {week.data && (
          <div className="card p-4">
            <WeeklyGoalBar focusedSeconds={week.data.focusedSeconds} goalSeconds={week.data.goalSeconds} />
          </div>
        )}
      </header>

      {actionError && <p role="alert" className="error">{actionError}</p>}

      {isLoading && (
        <p role="status" className="muted">{t('history.loading')}</p>
      )}

      {!isLoading && loadError && (
        <div role="alert" className="space-y-3">
          <p className="error">
            {getErrorMessage(loadError, t('history.loadFailed'))}
          </p>
          <Button
            onClick={() => {
              if (settings.isError) void settings.refetch()
              if (dateReady) void sessionsQuery.refetch()
            }}
          >
            {t('common.retry')}
          </Button>
        </div>
      )}

      {!isLoading && !loadError && dayGroups.length === 0 && (
        <section className="space-y-4 py-4">
          <p className="text-[1.25rem] font-semibold text-ink">
            {t('history.empty')}
          </p>
          <p className="muted">
            {t('history.emptyHint')}
          </p>
          <div>
            <Link to="/focus" className="button button-primary">
              {t('timer.startFocus')}
            </Link>
          </div>
        </section>
      )}

      {!isLoading && !loadError && dayGroups.length > 0 && timeZone && (
        <div className="space-y-8">
          {dayGroups.map((group) => {
            const headingId = `history-day-${group.day}`
            return (
              <section key={group.day} aria-labelledby={headingId} className="space-y-2">
                <div className="flex items-baseline justify-between gap-3">
                  <h2 id={headingId} className="text-[1rem] font-bold text-ink">
                    {formatCalendarDateHeading(group.day)}
                  </h2>
                  {group.focusedSeconds > 0 && (
                    <span className="duration-num text-[0.875rem] text-ink-soft">
                      {t('history.total', { duration: formatSessionDuration(group.focusedSeconds) })}
                    </span>
                  )}
                </div>
                <DayTimelineBar
                  day={group.day}
                  timeZone={timeZone}
                  sessions={group.sessions}
                  runs={group.runs}
                  nowMs={nowMs}
                />
                {group.sessions.length > 0 && (
                  <ul className="card divide-y divide-line px-4">
                  {group.sessions.map((session) => {
                    const startText = formatTimeInTimeZone(session.startedAt, timeZone)
                    const endText = formatTimeInTimeZone(session.endedAt, timeZone)
                    const taskTitles = resolveSessionTaskTitles(session, taskById)
                    const returnHref = safeExternalHref(session.returnLink)
                    const displaySeconds = sessionDisplaySeconds(session)
                    const showAttendance = session.outcome === 'AUTO_COMPLETED' && session.attendedUntil !== null

                    return (
                      <li key={session.id} className="py-3.5">
                        <div className="flex items-start justify-between gap-3">
                          <div className="min-w-0 flex-1 space-y-1">
                            <div className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
                              <span className="duration-num text-[0.875rem] text-ink-soft">
                                {startText}–{endText}
                              </span>
                              <span
                                className={[
                                  'duration-num text-[0.875rem] font-semibold',
                                  session.overlaps ? 'text-ink-soft' : 'text-dab',
                                ].join(' ')}
                              >
                                {formatSessionDuration(displaySeconds)}
                              </span>
                              {session.mode === 'FLOW' && (
                                <span className="rounded-full border border-hema/30 bg-hema/10 px-2 py-0.5 text-[0.75rem] font-semibold text-hema">
                                  {t('timer.flow')}
                                </span>
                              )}
                              {session.outcome === 'INTERRUPTED' && (
                                <span className="text-[0.875rem] text-ink-soft">
                                  {t('history.endedEarly')}
                                </span>
                              )}
                              {session.rating !== null && (
                                <span className="duration-num text-[0.8125rem] text-ink-soft">
                                  {t('history.rating', { rating: session.rating })}
                                </span>
                              )}
                              {session.distractions !== null && (
                                <span className="duration-num text-[0.8125rem] text-ink-soft">
                                  {t('history.distractions', { count: session.distractions })}
                                </span>
                              )}
                            </div>

                            <p className="font-semibold text-ink">{taskTitles}</p>

                            {session.resumeNote && (
                              <p className="text-[0.875rem] text-ink-soft">{session.resumeNote}</p>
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

                            {showAttendance && session.attendedUntil && (
                              <div className="flex flex-wrap items-center gap-x-3 gap-y-1 pt-0.5 text-[0.875rem] text-ink-soft">
                                <span>
                                  {session.mode === 'FLOW'
                                    ? t('complete.flowCutoff', { time: formatTimeInTimeZone(session.attendedUntil, timeZone) })
                                    : t('complete.deviceQuiet', { time: formatTimeInTimeZone(session.attendedUntil, timeZone) })}
                                </span>
                                <button
                                  type="button"
                                  disabled={trimSession.isPending}
                                  onClick={() =>
                                    trimSession.mutate({ id: session.id, version: session.version })
                                  }
                                  className="font-semibold text-hema underline-offset-2 hover:underline disabled:opacity-55"
                                >
                                  {t('complete.trim')}
                                </button>
                              </div>
                            )}

                            {session.overlaps && (
                              <div className="flex flex-wrap items-center gap-x-3 gap-y-1 pt-0.5 text-[0.875rem]">
                                <span className="text-ink-soft">{t('history.overlapping')}</span>
                                <button
                                  type="button"
                                  disabled={resolveSession.isPending}
                                  onClick={() =>
                                    resolveSession.mutate({
                                      id: session.id,
                                      version: session.version,
                                      action: 'KEEP',
                                    })
                                  }
                                  className="font-semibold text-hema underline-offset-2 hover:underline disabled:opacity-55"
                                >
                                  {t('history.keep')}
                                </button>
                                <button
                                  type="button"
                                  disabled={resolveSession.isPending}
                                  onClick={() =>
                                    resolveSession.mutate({
                                      id: session.id,
                                      version: session.version,
                                      action: 'DISCARD',
                                    })
                                  }
                                  className="font-semibold text-danger underline-offset-2 hover:underline disabled:opacity-55"
                                >
                                  {t('common.delete')}
                                </button>
                              </div>
                            )}
                          </div>

                          <div className="flex shrink-0 items-center gap-1">
                            <Button
                              variant="ghost"
                              onClick={() => setEditingSessionId(session.id)}
                            >
                              {t('common.edit')}
                            </Button>
                            <button
                              type="button"
                              aria-label={t('history.deleteSessionNamed', { titles: taskTitles })}
                              onClick={() => setDeletingSession(session)}
                              className="inline-flex min-h-11 min-w-11 items-center justify-center rounded-[8px] text-ink-soft hover:text-danger lg:min-h-9 lg:min-w-9"
                            >
                              <Trash2 className="h-4 w-4" aria-hidden="true" />
                            </button>
                          </div>
                        </div>
                      </li>
                    )
                  })}
                </ul>
                )}
                {group.runs.length > 0 && (
                  <ul aria-label={t('history.runs')} className="card divide-y divide-line px-4">
                    {group.runs.map((run) => {
                      const startText = formatTimeInTimeZone(run.startedAt, timeZone)
                      const endText = run.finishedAt
                        ? formatTimeInTimeZone(run.finishedAt, timeZone)
                        : t('history.running')
                      const durationText = formatFocusedSeconds(runDurationSeconds(run, nowMs)) || t('today.zeroMinutes')
                      const project = run.projectId ? projectById.get(run.projectId) : undefined
                      const task = run.taskId ? taskById.get(run.taskId) : undefined
                      const metricEntries = Object.entries(run.metrics ?? {})

                      return (
                        <li key={run.id} className="py-3">
                          <div className="flex items-start justify-between gap-3">
                            <div className="flex min-w-0 flex-1 items-start gap-2.5">
                              <span
                                aria-hidden="true"
                                className={`mt-1.5 h-8 w-1 shrink-0 rounded-full ${runStatusColorClass(run.status)}`}
                              />
                              <div className="min-w-0 flex-1 space-y-1">
                                <div className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
                                  <span className="duration-num text-[0.875rem] text-ink-soft">
                                    {startText}–{endText}
                                  </span>
                                  <span className={`duration-num text-[0.875rem] font-semibold ${runStatusTextClass(run.status)}`}>
                                    {durationText}
                                  </span>
                                  <span className={`text-[0.8125rem] font-medium ${runStatusTextClass(run.status)}`}>
                                    {runStatusLabel(run.status)}
                                  </span>
                                  {run.host && (
                                    <span className="text-[0.8125rem] text-ink-soft">{run.host}</span>
                                  )}
                                </div>
                                <p className="font-semibold text-ink wrap-anywhere">{run.name}</p>
                                {(project || task) && (
                                  <p className="text-[0.8125rem] text-ink-soft">
                                    {[project?.name, task?.title].filter(Boolean).join(' · ')}
                                  </p>
                                )}
                                {run.note && (
                                  <p className="text-[0.875rem] text-ink-soft wrap-anywhere">{run.note}</p>
                                )}
                                {metricEntries.length > 0 && (
                                  <div className="flex flex-wrap gap-1.5 pt-0.5">
                                    {metricEntries.map(([key, value]) => (
                                      <span
                                        key={key}
                                        className="duration-num rounded-full border border-line bg-surface px-2 py-0.5 text-[0.75rem] text-ink-soft"
                                      >
                                        {key}: {formatMetricValue(value)}
                                      </span>
                                    ))}
                                  </div>
                                )}
                              </div>
                            </div>
                            <div className="flex shrink-0 items-center gap-1">
                              <Button
                                variant="ghost"
                                aria-label={t('history.editRunNamed', { name: run.name })}
                                onClick={() => setEditingRunId(run.id)}
                              >
                                {t('common.edit')}
                              </Button>
                              <button
                                type="button"
                                aria-label={t('history.deleteRunNamed', { name: run.name })}
                                onClick={() => setDeletingRun(run)}
                                className="inline-flex min-h-11 min-w-11 items-center justify-center rounded-[8px] text-ink-soft hover:text-danger lg:min-h-9 lg:min-w-9"
                              >
                                <Trash2 className="h-4 w-4" aria-hidden="true" />
                              </button>
                            </div>
                          </div>
                        </li>
                      )
                    })}
                  </ul>
                )}
              </section>
            )
          })}
        </div>
      )}

      {dateReady && timeZone && (
        <ManualSessionSheet
          open={addSheetOpen}
          todayDate={todayDate}
          timeZone={timeZone}
          onClose={() => setAddSheetOpen(false)}
        />
      )}

      <SessionEditSheet
        session={editingSession}
        onClose={() => setEditingSessionId(null)}
      />

      <RunEditSheet
        run={editingRun}
        projects={projectsQuery.data ?? []}
        tasks={tasksQuery.data ?? []}
        onClose={() => setEditingRunId(null)}
      />

      <Dialog
        open={deletingSession !== null}
        title={t('history.deleteSessionTitle')}
        onClose={() => setDeletingSession(null)}
      >
        <div className="space-y-5">
          <p className="text-[1rem] text-ink">
            {t('history.deleteSessionBody')}
          </p>
          {deleteError && <p role="alert" className="error">{deleteError}</p>}
          <div className="flex flex-wrap items-center justify-end gap-2">
            <Button
              variant="ghost"
              onClick={() => setDeletingSession(null)}
              disabled={deleteSession.isPending}
            >
              {t('common.cancel')}
            </Button>
            <Button
              variant="danger"
              onClick={handleConfirmDelete}
              disabled={deleteSession.isPending}
            >
              {deleteSession.isPending ? t('common.deleting') : t('common.confirmDelete')}
            </Button>
          </div>
        </div>
      </Dialog>

      <Dialog
        open={deletingRun !== null}
        title={t('history.deleteRunTitle')}
        onClose={() => setDeletingRun(null)}
      >
        <div className="space-y-5">
          <p className="text-[1rem] text-ink">
            {t('history.deleteRunBody')}
          </p>
          {deleteRunError && <p role="alert" className="error">{deleteRunError}</p>}
          <div className="flex flex-wrap items-center justify-end gap-2">
            <Button
              variant="ghost"
              onClick={() => setDeletingRun(null)}
              disabled={deleteRun.isPending}
            >
              {t('common.cancel')}
            </Button>
            <Button
              variant="danger"
              onClick={handleConfirmDeleteRun}
              disabled={deleteRun.isPending}
            >
              {deleteRun.isPending ? t('common.deleting') : t('common.confirmDelete')}
            </Button>
          </div>
        </div>
      </Dialog>
    </div>
  )
}
