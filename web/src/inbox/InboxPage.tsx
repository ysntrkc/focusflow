import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { ApiError, getErrorMessage } from '../api/client'
import { getDayPlan, getSettings, type DayPlan, type Task } from '../api/phase1'
import {
  queryKeys,
  useDayPlanQuery,
  useInboxTasksQuery,
  usePutDayPlanMutation,
  useTodayDate,
  useUpdateTaskMutation,
} from '../api/queries'
import { todayInTimeZone } from '../lib/date'
import { Button } from '../ui/Button'

const dateFormat = new Intl.DateTimeFormat('tr-TR', { dateStyle: 'medium', timeStyle: 'short' })

type RetryAction =
  | { kind: 'add-to-today'; task: Task }
  | { kind: 'plan-only'; date: string; taskId: string }

export function InboxPage() {
  const queryClient = useQueryClient()
  const { date: todayDate, isReady: dateReady, settings } = useTodayDate()
  const inbox = useInboxTasksQuery()
  const dayPlan = useDayPlanQuery(todayDate, dateReady)
  const updateTask = useUpdateTaskMutation()
  const putDayPlan = usePutDayPlanMutation(todayDate)
  const [busyId, setBusyId] = useState<string | null>(null)
  const [actionError, setActionError] = useState('')
  const [retryAction, setRetryAction] = useState<RetryAction | null>(null)

  const items = [...(inbox.data ?? [])].sort((a, b) => a.createdAt.localeCompare(b.createdAt))

  async function ensureTodayPlanLoaded(): Promise<string> {
    const resolvedSettings = settings.isSuccess && settings.data.timeZone
      ? settings.data
      : await queryClient.fetchQuery({
          queryKey: queryKeys.settings,
          queryFn: ({ signal }) => getSettings(signal),
        })

    if (!resolvedSettings.timeZone) {
      throw new Error('Saat dilimi yüklenemedi. Tekrar deneyin.')
    }

    const resolvedDate = todayInTimeZone(resolvedSettings.timeZone)
    const planKey = queryKeys.dayPlan(resolvedDate)
    const planState = queryClient.getQueryState<DayPlan>(planKey)
    if (planState?.status !== 'success' || !planState.data) {
      await queryClient.fetchQuery({
        queryKey: planKey,
        queryFn: ({ signal }) => getDayPlan(resolvedDate, signal),
      })
    }

    return resolvedDate
  }

  async function addToToday(task: Task) {
    if (busyId) return
    setBusyId(task.id)
    setActionError('')
    setRetryAction(null)
    let resolvedDate = ''
    let taskMovedToTodo = false

    try {
      resolvedDate = await ensureTodayPlanLoaded()
      await updateTask.mutateAsync({
        id: task.id,
        version: task.version,
        patch: { status: 'TODO' },
      })
      taskMovedToTodo = true
      await putDayPlan.mutateAsync({
        date: resolvedDate,
        update: (confirmedIds) =>
          confirmedIds.includes(task.id) ? [...confirmedIds] : [...confirmedIds, task.id],
      })
    } catch (error) {
      if (!(error instanceof ApiError && error.status === 409)) {
        if (taskMovedToTodo && resolvedDate) {
          setRetryAction({ kind: 'plan-only', date: resolvedDate, taskId: task.id })
        } else {
          setRetryAction({ kind: 'add-to-today', task })
        }
        setActionError(
          getErrorMessage(
            error,
            taskMovedToTodo
              ? 'Görev bugünün planına eklenemedi. Tekrar deneyin.'
              : 'Bugünün planı yüklenemedi. Tekrar deneyin.',
          ),
        )
      }
    } finally {
      setBusyId(null)
    }
  }

  async function retryLastAction() {
    if (!retryAction || busyId) return
    if (retryAction.kind === 'add-to-today') {
      await addToToday(retryAction.task)
      return
    }

    const { date, taskId } = retryAction
    setBusyId(taskId)
    setActionError('')
    setRetryAction(null)
    try {
      await putDayPlan.mutateAsync({
        date,
        update: (confirmedIds) =>
          confirmedIds.includes(taskId) ? [...confirmedIds] : [...confirmedIds, taskId],
      })
    } catch (error) {
      setRetryAction({ kind: 'plan-only', date, taskId })
      setActionError(getErrorMessage(error, 'Görev bugünün planına eklenemedi. Tekrar deneyin.'))
    } finally {
      setBusyId(null)
    }
  }

  async function setStatus(task: Task, status: 'TODO' | 'DROPPED') {
    if (busyId) return
    setBusyId(task.id)
    setActionError('')
    setRetryAction(null)
    try {
      await updateTask.mutateAsync({
        id: task.id,
        version: task.version,
        patch: { status },
      })
    } catch (error) {
      if (!(error instanceof ApiError && error.status === 409)) {
        setActionError(getErrorMessage(error, 'Görev güncellenemedi. Tekrar deneyin.'))
      }
    } finally {
      setBusyId(null)
    }
  }

  return (
    <div className="space-y-6">
      <header>
        <h1>Gelen kutusu</h1>
      </header>

      {inbox.isPending && (
        <p role="status" className="muted">Gelen kutusu yükleniyor…</p>
      )}

      {inbox.isError && (
        <div role="alert" className="space-y-2">
          <p className="error">
            {getErrorMessage(inbox.error, 'Gelen kutusu yüklenemedi. Tekrar deneyin.')}
          </p>
          <Button onClick={() => { void inbox.refetch() }}>Tekrar dene</Button>
        </div>
      )}

      {actionError && (
        <div role="alert" className="space-y-2">
          <p className="error">{actionError}</p>
          {retryAction && (
            <Button disabled={busyId !== null} onClick={() => { void retryLastAction() }}>
              Tekrar dene
            </Button>
          )}
        </div>
      )}

      {!actionError && (settings.isError || dayPlan.isError) && (
        <div role="alert" className="space-y-2">
          <p className="error">
            {getErrorMessage(
              settings.error ?? dayPlan.error,
              'Bugünün planı yüklenemedi. Tekrar deneyin.',
            )}
          </p>
          <Button
            onClick={() => {
              if (settings.isError) {
                void settings.refetch()
              } else {
                void dayPlan.refetch()
              }
            }}
          >
            Tekrar dene
          </Button>
        </div>
      )}

      {!inbox.isPending && !inbox.isError && items.length === 0 && (
        <section className="space-y-2 py-6">
          <p className="text-[1.25rem] font-semibold text-ink">Gelen kutusu boş</p>
          <p className="muted">Aklına gelenleri hızlıca yakalayıp buradan sıraya alabilirsin.</p>
        </section>
      )}

      {!inbox.isPending && !inbox.isError && items.length > 0 && (
        <ul className="divide-y divide-line border-t border-b border-line">
          {items.map((task) => {
            const isBusy = busyId === task.id
            return (
              <li key={task.id} className="space-y-3 py-4">
                <div className="space-y-0.5">
                  <p className="font-semibold text-ink">{task.title}</p>
                  <p className="muted">
                    <time dateTime={task.createdAt}>
                      {dateFormat.format(new Date(task.createdAt))}
                    </time>
                  </p>
                </div>
                <div className="flex flex-wrap items-center gap-2">
                  <Button
                    variant="primary"
                    disabled={isBusy || settings.isError}
                    onClick={() => { void addToToday(task) }}
                  >
                    Bugüne ekle
                  </Button>
                  <Button
                    variant="secondary"
                    disabled={isBusy}
                    onClick={() => { void setStatus(task, 'TODO') }}
                  >
                    Yapılacak
                  </Button>
                  <Button
                    variant="ghost"
                    disabled={isBusy}
                    onClick={() => { void setStatus(task, 'DROPPED') }}
                  >
                    Bırak
                  </Button>
                </div>
              </li>
            )
          })}
        </ul>
      )}
    </div>
  )
}
