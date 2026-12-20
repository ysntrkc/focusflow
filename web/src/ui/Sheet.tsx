import { X } from 'lucide-react'
import { useId, useRef, type ReactNode } from 'react'
import { useModalDialog } from './useModalDialog'
import { t } from '../i18n'

export interface SheetProps {
  open: boolean
  title: string
  onClose: () => void
  children: ReactNode
}

export function Sheet({ open, title, onClose, children }: SheetProps) {
  const titleId = useId()
  const dialogRef = useRef<HTMLDialogElement>(null)
  const bodyRef = useRef<HTMLDivElement>(null)

  useModalDialog(open, onClose, dialogRef, bodyRef)

  if (!open) return null

  return (
    <dialog
      ref={dialogRef}
      aria-modal="true"
      aria-labelledby={titleId}
      tabIndex={-1}
      onCancel={(event) => {
        event.preventDefault()
        onClose()
      }}
      onMouseDown={(event) => {
        if (event.target === event.currentTarget) onClose()
      }}
      className="ff-sheet m-0 mt-auto max-h-[90dvh] w-full max-w-none rounded-t-[16px] rounded-b-none border-x-0 border-b-0 border-t border-line bg-surface p-0 text-ink shadow-2xl backdrop:bg-ink/35 lg:ml-auto lg:mt-0 lg:h-dvh lg:max-h-none lg:w-[28rem] lg:rounded-l-[16px] lg:rounded-r-none lg:border-l lg:border-t-0"
    >
      <div className="flex max-h-[90dvh] flex-col lg:h-full lg:max-h-none">
        <div className="flex items-center justify-between gap-4 border-b border-line px-6 py-4">
          <h2 id={titleId} className="text-[1.25rem] font-semibold text-ink">
            {title}
          </h2>
          <button
            type="button"
            onClick={onClose}
            aria-label={t('common.close')}
            className="inline-flex min-h-11 min-w-11 items-center justify-center rounded-[8px] text-ink-soft hover:text-ink lg:min-h-9 lg:min-w-9"
          >
            <X className="h-5 w-5" aria-hidden="true" />
          </button>
        </div>
        <div ref={bodyRef} className="flex-1 overflow-y-auto px-6 py-5">
          {children}
        </div>
      </div>
    </dialog>
  )
}
