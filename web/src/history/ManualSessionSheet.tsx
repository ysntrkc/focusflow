import { useState, type FormEvent } from 'react'
import { getErrorMessage } from '../api/client'
import { useActiveTasksQuery, useCreateSessionMutation } from '../api/queries'
import { resolveZonedDateTime } from '../lib/date'
import { useNotice } from '../shell/NoticeContext'
import { formatInstant } from '../timer/machine'
import { Button } from '../ui/Button'
import { Sheet } from '../ui/Sheet'
import { t } from '../i18n'

function ManualSessionForm({
  todayDate,
  timeZone,
  onClose,
}: {
  todayDate: string
  timeZone: string
  onClose: () => void
}) {
  const { showNotice } = useNotice()
  const activeTasksQuery = useActiveTasksQuery()
  const createSession = useCreateSessionMutation()

  const [date, setDate] = useState(todayDate)
  const [startTime, setStartTime] = useState('')
  const [endTime, setEndTime] = useState('')
  const [taskId, setTaskId] = useState('')
  const [note, setNote] = useState('')
  const [validationError, setValidationError] = useState<string | null>(null)

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (createSession.isPending) return

    const started = resolveZonedDateTime(date, startTime, timeZone)
    const ended = resolveZonedDateTime(date, endTime, timeZone)
    if (
      (!started.ok && started.reason === 'invalid_input')
      || (!ended.ok && ended.reason === 'invalid_input')
    ) {
      setValidationError(t('manual.missing'))
      return
    }
    if (!started.ok || !ended.ok) {
      setValidationError(t('manual.nonexistentTime'))
      return
    }
    const startedAt = started.instant
    const endedAt = ended.instant
    if (endedAt.getTime() <= startedAt.getTime()) {
      setValidationError(t('manual.endBeforeStart'))
      return
    }

    setValidationError(null)
    const startedIso = formatInstant(startedAt.getTime())
    const endedIso = formatInstant(endedAt.getTime())
    const trimmedNote = note.trim()

    createSession.mutate(
      {
        startedAt: startedIso,
        endedAt: endedIso,
        segments: [
          {
            taskId: taskId || null,
            startedAt: startedIso,
            endedAt: endedIso,
          },
        ],
        ...(trimmedNote ? { resumeNote: trimmedNote } : {}),
      },
      {
        onSuccess: (created) => {
          showNotice(
            created.overlaps
              ? t('manual.addedOverlap')
              : t('manual.added'),
          )
          onClose()
        },
      },
    )
  }

  const submitError = validationError
    ?? (createSession.error
      ? getErrorMessage(createSession.error, t('manual.addFailed'))
      : null)

  return (
    <form onSubmit={handleSubmit} className="space-y-4">
      <div>
        <label htmlFor="manual-session-date">{t('manual.date')}</label>
        <input
          id="manual-session-date"
          type="date"
          value={date}
          onChange={(event) => setDate(event.target.value)}
          disabled={createSession.isPending}
          required
        />
      </div>

      <div className="grid grid-cols-2 gap-3">
        <div>
          <label htmlFor="manual-session-start">{t('manual.start')}</label>
          <input
            id="manual-session-start"
            type="time"
            value={startTime}
            onChange={(event) => setStartTime(event.target.value)}
            disabled={createSession.isPending}
            required
          />
        </div>
        <div>
          <label htmlFor="manual-session-end">{t('manual.end')}</label>
          <input
            id="manual-session-end"
            type="time"
            value={endTime}
            onChange={(event) => setEndTime(event.target.value)}
            disabled={createSession.isPending}
            required
          />
        </div>
      </div>

      <div>
        <label htmlFor="manual-session-task">{t('manual.task')}</label>
        <select
          id="manual-session-task"
          value={taskId}
          onChange={(event) => setTaskId(event.target.value)}
          disabled={createSession.isPending}
        >
          <option value="">{t('manual.noTask')}</option>
          {(activeTasksQuery.data ?? []).map((task) => (
            <option key={task.id} value={task.id}>
              {task.title}
            </option>
          ))}
        </select>
      </div>

      <div>
        <label htmlFor="manual-session-note">{t('manual.note')}</label>
        <textarea
          id="manual-session-note"
          rows={3}
          placeholder={t('manual.notePlaceholder')}
          value={note}
          onChange={(event) => setNote(event.target.value)}
          disabled={createSession.isPending}
        />
      </div>

      {submitError && <p role="alert" className="error">{submitError}</p>}

      <div className="flex flex-wrap items-center justify-end gap-2 pt-2">
        <Button variant="ghost" onClick={onClose} disabled={createSession.isPending}>
          {t('common.cancel')}
        </Button>
        <Button variant="primary" type="submit" disabled={createSession.isPending}>
          {createSession.isPending ? t('common.adding') : t('common.save')}
        </Button>
      </div>
    </form>
  )
}

export function ManualSessionSheet({
  open,
  todayDate,
  timeZone,
  onClose,
}: {
  open: boolean
  todayDate: string
  timeZone: string
  onClose: () => void
}) {
  return (
    <Sheet open={open} title={t('manual.title')} onClose={onClose}>
      {open && (
        <ManualSessionForm
          key={`${todayDate}:${timeZone}`}
          todayDate={todayDate}
          timeZone={timeZone}
          onClose={onClose}
        />
      )}
    </Sheet>
  )
}
