import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { ApiError, getErrorMessage } from '../api/client'
import type { Task } from '../api/phase1'
import {
  queryKeys,
  useActiveTasksQuery,
  useDayPlanQuery,
  useDoneTasksQuery,
  usePutDayPlanMutation,
  useToggleTaskDoneMutation,
  useUpdateTaskMutation,
  useWeekQuery,
} from '../api/queries'
import { t } from '../i18n'
import {
  dateKeyInTimeZone,
  formatCalendarDateHeading,
  formatFocusedSeconds,
  shiftCalendarDate,
  weekStartDate,
} from '../lib/date'
import { useNotice } from '../shell/NoticeContext'
import { Button } from '../ui/Button'
import { Sheet } from '../ui/Sheet'
import { Switch } from '../ui/Switch'

export interface DayCloseSheetProps {
  open: boolean
  date: string
  timeZone: string
  onClose: () => void
}

/** End-of-day review (design §2.4): what got done, what moves to tomorrow, where to pick up. */
export function DayCloseSheet({ open, date, timeZone, onClose }: DayCloseSheetProps) {
  return (
    <Sheet open={open} title={t('dayClose.title')} onClose={onClose}>
      <DayCloseContent initialDate={date} timeZone={timeZone} onClose={onClose} />
    </Sheet>
  )
}

const REVIEW_STORAGE_KEY = 'focusflow.dayReview'

/** Tasks left out of tomorrow in this device's last review of the day; null if it had none. */
function readSkippedTasks(date: string): string[] | null {
  try {
    const stored = JSON.parse(localStorage.getItem(REVIEW_STORAGE_KEY) ?? 'null') as
      { date?: unknown; skipped?: unknown } | null
    return stored?.date === date && Array.isArray(stored.skipped) ? stored.skipped as string[] : null
  } catch {
    return null
  }
}

function storeSkippedTasks(date: string, skipped: string[]) {
  try {
    localStorage.setItem(REVIEW_STORAGE_KEY, JSON.stringify({ date, skipped }))
  } catch {
    // Without storage, reopening falls back to what tomorrow's plan holds.
  }
}

interface NoteDraft {
  text: string
  /** The saved note the draft started from, to notice an edit made elsewhere meanwhile. */
  base: string
}

function DayCloseContent({
  initialDate,
  timeZone,
  onClose,
}: {
  initialDate: string
  timeZone: string
  onClose: () => void
}) {
  // A review that runs past midnight still closes the day it was opened for.
  const [date] = useState(initialDate)
  const [skippedBefore] = useState(() => readSkippedTasks(initialDate))
  const tomorrow = shiftCalendarDate(date, 1)
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()
  const todayPlan = useDayPlanQuery(date)
  const tomorrowPlan = useDayPlanQuery(tomorrow)
  const activeTasks = useActiveTasksQuery()
  const doneTasks = useDoneTasksQuery()
  const week = useWeekQuery(weekStartDate(date))
  const toggleDone = useToggleTaskDoneMutation()
  const updateTask = useUpdateTaskMutation(false)
  const putDayPlan = usePutDayPlanMutation(tomorrow)
  const [moves, setMoves] = useState<Record<string, boolean>>({})
  const [drafts, setDrafts] = useState<Record<string, NoteDraft>>({})
  const [isSaving, setIsSaving] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const queries = [todayPlan, tomorrowPlan, activeTasks, doneTasks]
  const failed = queries.filter((query) => query.isError && query.data === undefined)

  if (failed.length > 0) {
    return (
      <div className="space-y-3" role="alert">
        <p className="error">{getErrorMessage(failed[0]?.error, t('dayClose.loadFailed'))}</p>
        <Button onClick={() => { for (const query of failed) void query.refetch() }}>
          {t('common.retry')}
        </Button>
      </div>
    )
  }
  if (!todayPlan.data || !tomorrowPlan.data || !activeTasks.data || !doneTasks.data) {
    return <p role="status" className="muted">{t('common.loading')}</p>
  }

  const plannedIds = todayPlan.data.taskIds
  const tomorrowIds = new Set(tomorrowPlan.data.taskIds)
  const activeById = new Map(activeTasks.data.map((task) => [task.id, task]))
  const unfinished = plannedIds
    .map((id) => activeById.get(id))
    .filter((task): task is Task => task !== undefined && task.status !== 'WAITING')
  // Planned tasks ticked off in a review that ran past midnight still belong to this day.
  const doneToday = doneTasks.data.filter((task) => {
    if (!task.completedAt) return false
    const doneOn = dateKeyInTimeZone(task.completedAt, timeZone)
    return doneOn === date || (doneOn > date && plannedIds.includes(task.id))
  })
  // Reopening the review shows the earlier choices; the first time, everything moves. A review done
  // on another device is only visible through tomorrow's plan.
  const reviewedBefore = plannedIds.some((id) => tomorrowIds.has(id))
  const focused = formatFocusedSeconds(
    week.data?.days.find((day) => day.date === date)?.focusedSeconds ?? 0,
  )

  function movesTomorrow(task: Task): boolean {
    const chosen = moves[task.id]
    if (chosen !== undefined) return chosen
    if (skippedBefore) return !skippedBefore.includes(task.id)
    return !reviewedBefore || tomorrowIds.has(task.id)
  }

  function changeNote(task: Task, text: string) {
    setDrafts((current) => ({
      ...current,
      [task.id]: { text, base: current[task.id]?.base ?? task.resumeNote ?? '' },
    }))
  }

  async function handleSave() {
    if (isSaving) return
    setIsSaving(true)
    setError(null)
    const moving = unfinished.filter(movesTomorrow).map((task) => task.id)
    const notMoving = new Set(
      [...unfinished, ...(doneTasks.data ?? []).filter((task) => plannedIds.includes(task.id))]
        .map((task) => task.id)
        .filter((id) => !moving.includes(id)),
    )
    try {
      for (const task of unfinished) {
        const text = drafts[task.id]?.text.trim()
        if (text === undefined || text === (task.resumeNote ?? '')) continue
        await updateTask.mutateAsync({
          id: task.id,
          version: task.version,
          patch: { resumeNote: text || null },
        })
      }
      await putDayPlan.mutateAsync({
        date: tomorrow,
        update: (confirmedIds) => {
          const kept = confirmedIds.filter((id) => !notMoving.has(id))
          return [...kept, ...moving.filter((id) => !kept.includes(id))]
        },
      })
    } catch (cause) {
      // Notes saved before the failure come back with new versions, so a retry skips them.
      await queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
      setError(
        cause instanceof ApiError && cause.status === 409
          ? t('dayClose.conflict')
          : getErrorMessage(cause, t('dayClose.saveFailed')),
      )
      setIsSaving(false)
      return
    }
    storeSkippedTasks(
      date,
      unfinished.map((task) => task.id).filter((id) => !moving.includes(id)),
    )
    showNotice(
      moving.length > 0 ? t('dayClose.closedWithTasks', { count: moving.length }) : t('dayClose.closed'),
    )
    onClose()
  }

  return (
    <div className="space-y-7">
      <section aria-labelledby="day-close-done" className="space-y-3">
        <h3 id="day-close-done" className="text-[1rem] font-bold text-ink">{t('dayClose.done')}</h3>
        {focused && (
          <p className="duration-num text-[1.5rem] leading-tight font-semibold text-ink">
            {t('dayClose.focused', { duration: focused })}
          </p>
        )}
        {doneToday.length > 0 && (
          <ul className="space-y-2">
            {doneToday.map((task) => (
              <li key={task.id} className="flex items-start gap-3">
                <input
                  type="checkbox"
                  checked
                  disabled={isSaving}
                  onChange={() => toggleDone.mutate({ task, done: false })}
                  aria-label={t('today.markDone', { title: task.title })}
                  className="mt-0.5 h-5 w-5 shrink-0 cursor-pointer"
                />
                <span className="min-w-0 text-ink-soft line-through wrap-anywhere">{task.title}</span>
              </li>
            ))}
          </ul>
        )}
        {!focused && doneToday.length === 0 && <p className="muted">{t('dayClose.nothingRecorded')}</p>}
      </section>

      {unfinished.length > 0 && (
        <section aria-labelledby="day-close-unfinished" className="space-y-3">
          <div className="space-y-1">
            <h3 id="day-close-unfinished" className="text-[1rem] font-bold text-ink">
              {t('dayClose.unfinished')}
            </h3>
            <p className="muted">
              {t('dayClose.unfinishedHint', { date: formatCalendarDateHeading(tomorrow) })}
            </p>
          </div>
          <ul className="divide-y divide-line">
            {unfinished.map((task) => {
              const draft = drafts[task.id]
              const savedNote = task.resumeNote ?? ''
              const changedElsewhere = draft !== undefined
                && savedNote !== draft.base
                && savedNote !== draft.text.trim()
              return (
                <li key={task.id} className="space-y-3 py-4 first:pt-0">
                  <div className="flex items-start gap-3">
                    <input
                      type="checkbox"
                      checked={false}
                      disabled={isSaving}
                      onChange={() => toggleDone.mutate({ task, done: true })}
                      aria-label={t('today.markDone', { title: task.title })}
                      className="mt-0.5 h-5 w-5 shrink-0 cursor-pointer"
                    />
                    <p className="min-w-0 flex-1 font-semibold text-ink wrap-anywhere">{task.title}</p>
                    <span className="flex shrink-0 items-center gap-2">
                      <span aria-hidden="true" className="text-[0.8125rem] text-ink-soft">
                        {t('dayClose.tomorrow')}
                      </span>
                      <Switch
                        checked={movesTomorrow(task)}
                        disabled={isSaving}
                        onCheckedChange={(checked) =>
                          setMoves((current) => ({ ...current, [task.id]: checked }))}
                        aria-label={t('dayClose.moveNamed', { title: task.title })}
                      />
                    </span>
                  </div>
                  <div>
                    <label htmlFor={`day-close-note-${task.id}`}>{t('timer.resumeNote')}</label>
                    <textarea
                      id={`day-close-note-${task.id}`}
                      rows={1}
                      disabled={isSaving}
                      placeholder={t('dayClose.notePlaceholder')}
                      value={draft?.text ?? savedNote}
                      onChange={(event) => changeNote(task, event.target.value)}
                    />
                    {changedElsewhere && (
                      <p className="muted mt-1">
                        {savedNote
                          ? t('dayClose.noteElsewhere', { note: savedNote })
                          : t('dayClose.noteClearedElsewhere')}
                      </p>
                    )}
                  </div>
                </li>
              )
            })}
          </ul>
        </section>
      )}

      {(error || toggleDone.isError) && (
        <p role="alert" className="error">
          {error ?? getErrorMessage(toggleDone.error, t('dayClose.saveFailed'))}
        </p>
      )}

      <div className="flex flex-wrap gap-3">
        <Button
          variant="primary"
          disabled={isSaving || toggleDone.isPending}
          onClick={() => void handleSave()}
        >
          {isSaving ? t('common.saving') : t('dayClose.submit')}
        </Button>
        <Button variant="ghost" disabled={isSaving} onClick={onClose}>{t('common.cancel')}</Button>
      </div>
    </div>
  )
}
