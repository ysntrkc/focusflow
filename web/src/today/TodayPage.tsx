import { ArrowDown, ArrowUp, ExternalLink, Flag, Moon, Plus, X } from 'lucide-react'
import { useEffect, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { getErrorMessage } from '../api/client'
import { defaultUserSettings, type Task } from '../api/phase1'
import {
  useActiveTasksQuery,
  useDayPlanQuery,
  useDoneTasksQuery,
  useMilestonesQuery,
  useProjectsQuery,
  usePutDayPlanMutation,
  useRunningRunsQuery,
  useTodayDate,
  useToggleTaskDoneMutation,
  useWeekQuery,
} from '../api/queries'
import { WeeklyGoalBar } from '../history/WeeklyGoalBar'
import {
  formatCalendarDateHeading,
  formatFocusedSeconds,
  formatShortCalendarDate,
  safeExternalHref,
  weekStartDate,
} from '../lib/date'
import {
  formatTaskProgress,
  formatTodayMilestoneLine,
  selectFirstReadyTask,
  selectTodayMilestone,
} from '../milestones/forecast'
import { runDurationSeconds } from '../runs/DayTimelineBar'
import { TaskEditSheet } from '../tasks/TaskEditSheet'
import { useIsDesktop } from '../shell/useIsDesktop'
import { TaskRowMenu } from '../tasks/TaskRowMenu'
import { useTimer, useTimerCommands } from '../timer/TimerProvider'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'
import { PageHeader } from '../ui/PageHeader'
import { ExternalAnchor } from '../ui/ExternalLink'
import { t } from '../i18n'
import { DayCloseSheet } from './DayCloseSheet'

export function TodayPage() {
  const [editingTask, setEditingTask] = useState<Task | null>(null)
  const navigate = useNavigate()
  const [searchParams, setSearchParams] = useSearchParams()
  const { date: todayDate, timeZone, isReady: dateReady, settings } = useTodayDate()
  const { snapshot: timerSnapshot } = useTimer()
  const timerCommands = useTimerCommands()
  const dayPlan = useDayPlanQuery(todayDate, dateReady)
  const activeTasks = useActiveTasksQuery()
  const doneTasks = useDoneTasksQuery()
  const projects = useProjectsQuery(editingTask !== null)
  const milestones = useMilestonesQuery(null, 'open')
  const runningRunsQuery = useRunningRunsQuery()
  const toggleDone = useToggleTaskDoneMutation()
  const putDayPlan = usePutDayPlanMutation(todayDate)
  const [nowMs, setNowMs] = useState(() => Date.now())
  const runningRuns = runningRunsQuery.data ?? []

  useEffect(() => {
    if (runningRuns.length === 0) return
    const id = window.setInterval(() => setNowMs(Date.now()), 60_000)
    return () => window.clearInterval(id)
  }, [runningRuns.length])

  const week = useWeekQuery(weekStartDate(todayDate))
  // On desktop the Now panel beside Today carries the weekly goal.
  const isDesktop = useIsDesktop()

  const isLoading = settings.isPending || (dateReady && dayPlan.isPending) || activeTasks.isPending
  const loadError = settings.error ?? dayPlan.error ?? activeTasks.error
  const dayPlanReady = dateReady && dayPlan.isSuccess

  const taskById = new Map<string, Task>()
  for (const task of doneTasks.data ?? []) {
    taskById.set(task.id, task)
  }
  for (const task of activeTasks.data ?? []) {
    taskById.set(task.id, task)
  }

  const followUps = (activeTasks.data ?? [])
    .filter((task) => task.status === 'WAITING' && task.followUpOn && task.followUpOn <= todayDate)
    .sort((a, b) => (a.followUpOn ?? '').localeCompare(b.followUpOn ?? ''))

  const orderedIds = (dayPlan.data?.taskIds ?? []).filter((id) => {
    const task = taskById.get(id)
    return task && task.status !== 'WAITING'
  })
  const plannedTasks = orderedIds
    .map((id) => taskById.get(id))
    .filter((task): task is Task => Boolean(task))

  const heroTask = plannedTasks.find((task) => task.status !== 'DONE') ?? null
  const remainingTasks = heroTask
    ? plannedTasks.filter((task) => task.id !== heroTask.id)
    : plannedTasks

  function moveTask(taskId: string, delta: -1 | 1) {
    if (!dayPlanReady) return
    const visibleIndex = orderedIds.indexOf(taskId)
    if (visibleIndex === -1) return
    const neighborId = orderedIds[visibleIndex + delta]
    if (neighborId === undefined) return

    putDayPlan.mutate({
      date: todayDate,
      update: (confirmedIds) => {
        const fromIndex = confirmedIds.indexOf(taskId)
        const toIndex = confirmedIds.indexOf(neighborId)
        if (fromIndex === -1 || toIndex === -1) return [...confirmedIds]
        const next = [...confirmedIds]
        next[fromIndex] = neighborId
        next[toIndex] = taskId
        return next
      },
    })
  }

  function removeTask(taskId: string) {
    if (!dayPlanReady) return
    putDayPlan.mutate({
      date: todayDate,
      update: (confirmedIds) => confirmedIds.filter((id) => id !== taskId),
    })
  }

  const heroReturnHref = safeExternalHref(heroTask?.returnLink)
  const isTimerActive = timerSnapshot?.status === 'RUNNING' || timerSnapshot?.status === 'PAUSED'
  const canStartFiveMin = timerSnapshot?.status === 'IDLE'
  const todayMilestone = selectTodayMilestone(milestones.data ?? [], plannedTasks)

  function handleStartFiveMinutes(taskId: string) {
    void timerCommands.start({
      phase: 'FOCUS',
      durationSeconds: 300,
      taskId,
    })
  }

  function handleTodayMilestoneClick() {
    if (!todayMilestone) return
    const { milestone } = todayMilestone
    if (timerSnapshot?.status === 'IDLE') {
      const readyTask = selectFirstReadyTask(milestone.id, activeTasks.data ?? [])
      if (readyTask) {
        const minutes = readyTask.focusMinutes ?? settings.data?.focusMinutes ?? defaultUserSettings.focusMinutes
        void timerCommands.start({
          phase: 'FOCUS',
          durationSeconds: minutes * 60,
          taskId: readyTask.id,
        })
        return
      }
    }
    void navigate(
      `/tasks?project=${encodeURIComponent(milestone.projectId)}&milestone=${encodeURIComponent(milestone.id)}`,
    )
  }

  return (
    <div className="space-y-8">
      <PageHeader
        title={t('today.title')}
        meta={todayDate
          ? (
              <>
                <time dateTime={todayDate}>{formatCalendarDateHeading(todayDate)}</time>
                {plannedTasks.length > 0 && <span>{` · ${t('today.taskCount', { count: plannedTasks.length })}`}</span>}
              </>
            )
          : undefined}
        actions={!isLoading && !loadError
          ? (
              <>
                <Link to="/?review=day" className="button button-ghost">
                  <Moon className="size-4" aria-hidden="true" />
                  {t('dayClose.title')}
                </Link>
                {heroTask && (
                  <Link to="/tasks" className="button">
                    <Plus className="size-4" aria-hidden="true" />
                    {t('today.pick')}
                  </Link>
                )}
              </>
            )
          : undefined}
      />

      {!isLoading && !loadError && todayMilestone && (
        <section aria-label={t('today.milestone')}>
          <button
            type="button"
            onClick={handleTodayMilestoneClick}
            disabled={timerCommands.isPending}
            className="card flex w-full flex-wrap items-center justify-between gap-2 px-4 py-2.5 text-left text-[0.9375rem] hover:border-hema"
          >
            <span className="min-w-0 font-medium text-ink wrap-anywhere">
              {formatTodayMilestoneLine(todayMilestone.milestone)}
            </span>
            {todayMilestone.lateOthersCount > 0 && (
              <span className="shrink-0 rounded-full bg-danger/10 px-2 py-0.5 text-[0.75rem] font-semibold text-danger">
                {t('today.lateOthers', { count: todayMilestone.lateOthersCount })}
              </span>
            )}
          </button>
        </section>
      )}

      {isLoading && (
        <p role="status" className="muted">{t('today.loading')}</p>
      )}

      {!isLoading && loadError && (
        <div className="space-y-3" role="alert">
          <p className="error">
            {getErrorMessage(loadError, t('today.loadFailed'))}
          </p>
          <Button
            onClick={() => {
              if (settings.isError) void settings.refetch()
              if (dateReady) void dayPlan.refetch()
              void activeTasks.refetch()
              void doneTasks.refetch()
            }}
          >
            {t('common.retry')}
          </Button>
        </div>
      )}

      {!isLoading && !loadError && plannedTasks.length === 0 && (
        <section className="card space-y-4 p-8 text-center">
          <p className="text-[1.25rem] font-semibold text-ink">{t('today.pickTitle')}</p>
          <p className="muted">
            {t('today.pickHint')}
          </p>
          <div>
            <Link to="/tasks" className="button button-primary">
              {t('today.pick')}
            </Link>
          </div>
        </section>
      )}

      {!isLoading && !loadError && heroTask && (
        <Card as="section" aria-labelledby="today-hero-title" className="space-y-5 p-6">
          <div className="space-y-2">
            <p className="inline-flex items-center gap-2 text-[0.8125rem] font-semibold text-hema">
              <span aria-hidden="true" className="size-2 rounded-full bg-hema" />
              {t('today.now')}
            </p>
            <h2
              id="today-hero-title"
              className="text-[1.375rem] leading-7 font-bold tracking-[-0.01em] text-ink sm:text-[1.625rem] sm:leading-8"
            >
              {heroTask.title}
            </h2>
            {heroTask.nextStep && (
              <p className="text-[1rem] text-ink-soft">{heroTask.nextStep}</p>
            )}
            {heroTask.checklist.length > 0 && (
              <p className="flex items-baseline gap-2 muted">
                {t('today.checklist')}
                <span className="duration-num text-dab">
                  {heroTask.checklist.filter((item) => item.done).length}/{heroTask.checklist.length}
                </span>
              </p>
            )}
          </div>

          {(heroTask.resumeNote || heroReturnHref) && (
            <div className="flex gap-3 rounded-[10px] bg-surface-sunken p-3.5">
              <Flag className="mt-0.5 size-[18px] shrink-0 text-dab" aria-hidden="true" />
              <div className="min-w-0 space-y-1">
              <p className="text-[0.8125rem] font-semibold text-ink-soft">{t('timer.resumeNote')}</p>
              {heroTask.resumeNote && (
                <p className="text-[1rem] text-ink">{heroTask.resumeNote}</p>
              )}
              {heroReturnHref && (
                <p>
                  <ExternalAnchor
                    href={heroReturnHref}
                    className="inline-flex items-center gap-1.5 text-[0.875rem] font-semibold text-hema"
                  >
                    <span>{t('timer.open')}</span>
                    <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
                  </ExternalAnchor>
                </p>
              )}
              </div>
            </div>
          )}

          <div className="flex flex-wrap items-center gap-3">
            <Link
              to={isTimerActive ? '/focus' : `/focus?task=${encodeURIComponent(heroTask.id)}`}
              className="button button-primary"
            >
              {isTimerActive ? t('timer.focusPage') : t('timer.startFocus')}
            </Link>
            {!isTimerActive && (
              <Button
                disabled={!canStartFiveMin || timerCommands.isPending}
                onClick={() => handleStartFiveMinutes(heroTask.id)}
              >
                {t('today.startFiveMin')}
              </Button>
            )}
            <Button
              variant="ghost"
              onClick={() => toggleDone.mutate({ task: heroTask, done: true })}
            >
              {t('timer.finish')}
            </Button>
            <Button
              variant="ghost"
              disabled={!dayPlanReady}
              onClick={() => removeTask(heroTask.id)}
            >
              {t('today.removeFromToday')}
            </Button>
          </div>
        </Card>
      )}

      {!isLoading && !loadError && plannedTasks.length > 0 && !heroTask && (
        <Card as="section" padded className="space-y-3">
          <p className="text-[1.25rem] font-semibold text-sage">{t('today.allDone')}</p>
          <div>
            <Link to="/tasks" className="button">
              {t('today.pick')}
            </Link>
          </div>
        </Card>
      )}

      {week.data && !isDesktop && (
        <section aria-label={t('today.weeklyProgress')}>
          <WeeklyGoalBar focusedSeconds={week.data.focusedSeconds} goalSeconds={week.data.goalSeconds} />
        </section>
      )}

      {runningRuns.length > 0 && (
        <section aria-labelledby="today-running-runs-title" className="space-y-2">
          <div className="flex items-baseline justify-between gap-2">
            <h2 id="today-running-runs-title" className="text-[1rem] font-bold text-ink">
              {t('today.runningRuns')}
            </h2>
            <Link to="/history" className="text-[0.875rem] font-semibold text-hema hover:underline">
              {t('today.history')}
            </Link>
          </div>
          <ul className="card divide-y divide-line px-4">
            {runningRuns.map((run) => {
              const elapsed = formatFocusedSeconds(runDurationSeconds(run, nowMs)) || t('today.zeroMinutes')
              return (
                <li key={run.id} className="flex flex-wrap items-baseline justify-between gap-2 py-2.5">
                  <span className="min-w-0 font-medium text-ink wrap-anywhere">
                    {run.name} — <span className="duration-num text-hema">{elapsed}</span>
                  </span>
                  {run.host && <span className="text-[0.8125rem] text-ink-soft">{run.host}</span>}
                </li>
              )
            })}
          </ul>
        </section>
      )}

      {dateReady && followUps.length > 0 && (
        <section aria-labelledby="today-follow-up-title" className="space-y-3">
          <h2 id="today-follow-up-title" className="text-[1rem] font-bold text-ink">{t('today.followUpTime')}</h2>
          <ul className="card divide-y divide-line px-4">
            {followUps.map((task) => (
              <li key={task.id} className="flex items-start justify-between gap-3 py-3.5">
                <div className="min-w-0 space-y-1 wrap-anywhere">
                  <p id={`follow-up-${task.id}`} className="font-semibold">{task.title}</p>
                  {task.waitingOn && <p className="muted">{task.waitingOn}</p>}
                  {task.followUpOn && (
                    <p className="muted">
                      {t('today.followUp')} <time dateTime={task.followUpOn}>{formatShortCalendarDate(task.followUpOn)}</time>
                    </p>
                  )}
                </div>
                <Button
                  className="shrink-0"
                  aria-describedby={`follow-up-${task.id}`}
                  onClick={() => setEditingTask(task)}
                >
                  {t('today.followedUp')}
                </Button>
              </li>
            ))}
          </ul>
        </section>
      )}

      {!isLoading && !loadError && remainingTasks.length > 0 && (
        <section aria-labelledby="today-list-title" className="space-y-3">
          <h2 id="today-list-title" className="text-[1rem] font-bold text-ink">
            {t('today.rest')}
          </h2>
          <ul className="card divide-y divide-line px-4">
            {remainingTasks.map((task) => {
              const planIndex = orderedIds.indexOf(task.id)
              const isDone = task.status === 'DONE'
              const focused = formatTaskProgress(task.focusedSeconds, task.estimateMinutes)

              return (
                <li key={task.id} className="flex items-start gap-3 py-3.5">
                  <div className="pt-0.5">
                    <input
                      type="checkbox"
                      checked={isDone}
                      onChange={() => toggleDone.mutate({ task, done: !isDone })}
                      aria-label={t('today.markDone', { title: task.title })}
                      className="h-5 w-5 cursor-pointer"
                    />
                  </div>
                  <div className="min-w-0 flex-1 space-y-0.5">
                    <p className={isDone ? 'text-ink-soft line-through' : 'font-semibold text-ink'}>
                      {task.title}
                    </p>
                    {task.nextStep && (
                      <p className="muted">{task.nextStep}</p>
                    )}
                    {focused && (
                      <p className="duration-num text-[0.875rem] text-dab">{focused}</p>
                    )}
                  </div>
                  <div className="flex shrink-0 items-center gap-1">
                    {!isDone && (
                      <TaskRowMenu
                        taskTitle={task.title}
                        canStartFiveMin={canStartFiveMin}
                        isPending={timerCommands.isPending}
                        onStartFiveMin={() => handleStartFiveMinutes(task.id)}
                      />
                    )}
                    <button
                      type="button"
                      onClick={() => moveTask(task.id, -1)}
                      disabled={!dayPlanReady || planIndex <= 0}
                      aria-label={t('today.moveUp', { title: task.title })}
                      className="inline-flex min-h-11 min-w-11 items-center justify-center rounded-[8px] text-ink-soft hover:text-ink disabled:opacity-35 lg:min-h-9 lg:min-w-9"
                    >
                      <ArrowUp className="h-4 w-4" aria-hidden="true" />
                    </button>
                    <button
                      type="button"
                      onClick={() => moveTask(task.id, 1)}
                      disabled={!dayPlanReady || planIndex === -1 || planIndex >= orderedIds.length - 1}
                      aria-label={t('today.moveDown', { title: task.title })}
                      className="inline-flex min-h-11 min-w-11 items-center justify-center rounded-[8px] text-ink-soft hover:text-ink disabled:opacity-35 lg:min-h-9 lg:min-w-9"
                    >
                      <ArrowDown className="h-4 w-4" aria-hidden="true" />
                    </button>
                    <button
                      type="button"
                      onClick={() => removeTask(task.id)}
                      disabled={!dayPlanReady}
                      aria-label={t('today.removeNamed', { title: task.title })}
                      className="inline-flex min-h-11 min-w-11 items-center justify-center rounded-[8px] text-ink-soft hover:text-danger disabled:opacity-35 lg:min-h-9 lg:min-w-9"
                    >
                      <X className="h-4 w-4" aria-hidden="true" />
                    </button>
                  </div>
                </li>
              )
            })}
          </ul>
        </section>
      )}

      <TaskEditSheet task={editingTask} projects={projects.data ?? []} onClose={() => setEditingTask(null)} />

      {timeZone && (
        <DayCloseSheet
          open={searchParams.get('review') === 'day'}
          date={todayDate}
          timeZone={timeZone}
          onClose={() => setSearchParams({}, { replace: true })}
        />
      )}

      {putDayPlan.isError && (
        <p role="alert" className="error">
          {getErrorMessage(putDayPlan.error, t('today.updateFailed'))}
        </p>
      )}
    </div>
  )
}
