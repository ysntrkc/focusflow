import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useState, type FormEvent } from 'react'
import { getErrorMessage } from '../api/client'
import { createTask } from '../api/phase1'
import { queryKeys } from '../api/queries'
import { useAuth } from '../auth/AuthProvider'
import { uuidv7 } from '../lib/uuidv7'
import { useNotice } from '../shell/NoticeContext'
import { Button } from '../ui/Button'
import { Dialog } from '../ui/Dialog'
import {
  CAPTURE_STORAGE_ERROR_MESSAGE,
  CaptureStorageError,
  enqueueCapture,
  isNetworkFailure,
} from './captureQueue'

export const OFFLINE_CAPTURE_NOTICE = 'Bağlantı gelince eklenecek'

export interface QuickCaptureDialogProps {
  open: boolean
  onClose: () => void
}

export function QuickCaptureDialog({ open, onClose }: QuickCaptureDialogProps) {
  const queryClient = useQueryClient()
  const { user } = useAuth()
  const { showNotice } = useNotice()
  const [title, setTitle] = useState('')
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    if (!open) return
    setTitle('')
    setError('')
  }, [open])

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const trimmed = title.trim()
    if (!trimmed || pending) return

    const id = uuidv7()
    setPending(true)
    setError('')

    try {
      await createTask({ id, title: trimmed, status: 'INBOX' })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
      setTitle('')
      onClose()
    } catch (err) {
      if (isNetworkFailure(err)) {
        if (!user) {
          setError('Oturum kapalı. Giriş yaptıktan sonra tekrar dene.')
          return
        }
        try {
          enqueueCapture(user.id, { id, title: trimmed, createdAt: new Date().toISOString() })
          showNotice(OFFLINE_CAPTURE_NOTICE)
          setTitle('')
          onClose()
        } catch (storageErr) {
          setError(
            storageErr instanceof CaptureStorageError
              ? storageErr.message
              : CAPTURE_STORAGE_ERROR_MESSAGE,
          )
        }
      } else {
        setError(getErrorMessage(err, 'Görev eklenemedi. Tekrar deneyin.'))
      }
    } finally {
      setPending(false)
    }
  }

  return (
    <Dialog open={open} title="Gelen kutusuna ekle" onClose={onClose}>
      <form
        className="space-y-4"
        onSubmit={(event) => { void submit(event) }}
        aria-describedby={error ? 'quick-capture-error' : undefined}
      >
        <div>
          <label htmlFor="quick-capture-title" className="sr-only">
            Görev başlığı
          </label>
          <input
            id="quick-capture-title"
            name="title"
            type="text"
            autoFocus
            value={title}
            onChange={(event) => setTitle(event.target.value)}
            placeholder="Ne yakalamak istiyorsun?"
            autoComplete="off"
            required
          />
        </div>
        {error && (
          <p id="quick-capture-error" role="alert" className="error">
            {error}
          </p>
        )}
        <div className="flex flex-wrap items-center justify-end gap-2">
          <Button variant="ghost" onClick={onClose} disabled={pending}>
            Vazgeç
          </Button>
          <Button variant="primary" type="submit" disabled={pending || !title.trim()}>
            {pending ? 'Ekleniyor…' : 'Gelen kutusuna ekle'}
          </Button>
        </div>
      </form>
    </Dialog>
  )
}
