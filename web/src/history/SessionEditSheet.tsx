import { useState, type FormEvent } from 'react'
import { ApiError, getErrorMessage } from '../api/client'
import { useUpdateSessionMutation } from '../api/queries'
import type { SessionResponse, UpdateSessionRequest } from '../api/timer'
import { Button } from '../ui/Button'
import { Sheet } from '../ui/Sheet'
import { TextField } from '../ui/TextField'
import { t } from '../i18n'

const RATING_VALUES = [1, 2, 3, 4, 5] as const
const MAX_DISTRACTIONS = 99

function toNullable(value: string): string | null {
  const trimmed = value.trim()
  return trimmed ? trimmed : null
}

function SessionEditForm({
  session,
  onClose,
}: {
  session: SessionResponse
  onClose: () => void
}) {
  const [resumeNote, setResumeNote] = useState(session.resumeNote ?? '')
  const [returnLink, setReturnLink] = useState(session.returnLink ?? '')
  const [rating, setRating] = useState<number | null>(session.rating)
  const [distractionsText, setDistractionsText] = useState(
    session.distractions !== null ? String(session.distractions) : '',
  )
  const updateSession = useUpdateSessionMutation()

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (updateSession.isPending) return

    const parsedDistractions = distractionsText.trim() === ''
      ? null
      : Math.min(MAX_DISTRACTIONS, Math.max(0, Math.floor(Number(distractionsText))))
    const normalizedDistractions = parsedDistractions !== null && Number.isFinite(parsedDistractions)
      ? parsedDistractions
      : null

    const patch: UpdateSessionRequest = {
      resumeNote: toNullable(resumeNote),
      returnLink: toNullable(returnLink),
    }
    if (rating !== session.rating) {
      patch.rating = rating
    }
    if (normalizedDistractions !== session.distractions) {
      patch.distractions = normalizedDistractions
    }

    updateSession.mutate(
      {
        id: session.id,
        version: session.version,
        patch,
      },
      {
        onSuccess: () => onClose(),
      },
    )
  }

  const saveError = updateSession.error
    && !(updateSession.error instanceof ApiError && updateSession.error.status === 409)
    ? getErrorMessage(updateSession.error, t('sessionEdit.saveFailed'))
    : null

  return (
    <form onSubmit={handleSubmit} className="space-y-4">
      <div>
        <label htmlFor="session-edit-resume-note">{t('timer.resumeNote')}</label>
        <textarea
          id="session-edit-resume-note"
          rows={3}
          value={resumeNote}
          onChange={(event) => setResumeNote(event.target.value)}
        />
      </div>

      <TextField
        id="session-edit-return-link"
        label={t('complete.returnLink')}
        inputMode="url"
        placeholder="https://…"
        value={returnLink}
        onChange={(event) => setReturnLink(event.target.value)}
      />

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
                onClick={() => setRating((prev) => (prev === value ? null : value))}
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

      <TextField
        id="session-edit-distractions"
        label={t('sessionEdit.distractions')}
        type="number"
        inputMode="numeric"
        min={0}
        max={MAX_DISTRACTIONS}
        placeholder={t('sessionEdit.optional')}
        value={distractionsText}
        onChange={(event) => setDistractionsText(event.target.value)}
      />

      {saveError && <p role="alert" className="error">{saveError}</p>}

      <div className="flex flex-wrap items-center justify-end gap-2 pt-2">
        <Button variant="ghost" onClick={onClose} disabled={updateSession.isPending}>
          {t('common.cancel')}
        </Button>
        <Button variant="primary" type="submit" disabled={updateSession.isPending}>
          {updateSession.isPending ? t('common.saving') : t('common.save')}
        </Button>
      </div>
    </form>
  )
}

export function SessionEditSheet({
  session,
  onClose,
}: {
  session: SessionResponse | null
  onClose: () => void
}) {
  return (
    <Sheet open={session !== null} title={t('sessionEdit.title')} onClose={onClose}>
      {session && (
        <SessionEditForm
          key={`${session.id}:${session.version}`}
          session={session}
          onClose={onClose}
        />
      )}
    </Sheet>
  )
}
