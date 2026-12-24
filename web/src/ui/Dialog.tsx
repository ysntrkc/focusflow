import { X } from 'lucide-react'
import { useId, useRef, type ReactNode } from 'react'
import { useModalDialog } from './useModalDialog'
import { t } from '../i18n'

export interface DialogProps {
  open: boolean
  title: string
  onClose: () => void
  dismissible?: boolean
  /** Runs before Escape closes the dialog; return true when the key was used for something else. */
  onEscape?: () => boolean
  children: ReactNode
}

export function Dialog({ open, title, onClose, dismissible = true, onEscape, children }: DialogProps) {
  const titleId = useId()
  const dialogRef = useRef<HTMLDialogElement>(null)
  const bodyRef = useRef<HTMLDivElement>(null)

  useModalDialog(open, () => { if (dismissible) onClose() }, dialogRef, bodyRef, onEscape)

  if (!open) return null

  return (
    <dialog
      ref={dialogRef}
      aria-modal="true"
      aria-labelledby={titleId}
      tabIndex={-1}
      onCancel={(event) => {
        event.preventDefault()
        if (dismissible) onClose()
      }}
      onMouseDown={(event) => {
        if (dismissible && event.target === event.currentTarget) onClose()
      }}
      className="m-auto w-[min(32rem,calc(100vw-2rem))] max-w-none overflow-visible rounded-[16px] border border-line bg-surface p-0 text-ink shadow-xl backdrop:bg-ink/35"
    >
      <div className="p-6">
        <div className="mb-4 flex items-center justify-between gap-4">
          <h2 id={titleId} className="text-[1.25rem] font-semibold text-ink">
            {title}
          </h2>
          <button
            type="button"
            disabled={!dismissible}
            onClick={() => {
              if (dismissible) onClose()
            }}
            aria-label={t('common.close')}
            className="inline-flex min-h-11 min-w-11 items-center justify-center rounded-[8px] text-ink-soft hover:text-ink disabled:cursor-not-allowed disabled:opacity-55 lg:min-h-9 lg:min-w-9"
          >
            <X className="h-5 w-5" aria-hidden="true" />
          </button>
        </div>
        <div ref={bodyRef}>
          {children}
        </div>
      </div>
    </dialog>
  )
}
