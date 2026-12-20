import { MoreHorizontal } from 'lucide-react'
import { useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent } from 'react'
import { t } from '../i18n'

export interface TaskRowMenuProps {
  taskTitle: string
  canStartFiveMin: boolean
  isPending: boolean
  onStartFiveMin: () => void
}

export function TaskRowMenu({
  taskTitle,
  canStartFiveMin,
  isPending,
  onStartFiveMin,
}: TaskRowMenuProps) {
  const [open, setOpen] = useState(false)
  const containerRef = useRef<HTMLDivElement | null>(null)
  const triggerRef = useRef<HTMLButtonElement>(null)
  const menuRef = useRef<HTMLDivElement>(null)

  function closeAndRestoreFocus() {
    setOpen(false)
    triggerRef.current?.focus()
  }

  function enabledItems() {
    return Array.from(menuRef.current?.querySelectorAll<HTMLButtonElement>('[role="menuitem"]:enabled') ?? [])
  }

  useLayoutEffect(() => {
    if (!open) return
    const first = enabledItems()[0] ?? menuRef.current
    first?.focus()
  }, [open])

  function handleMenuKey(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key === 'Tab') {
      closeAndRestoreFocus()
      return
    }
    if (event.key === 'Escape') {
      event.preventDefault()
      event.stopPropagation()
      closeAndRestoreFocus()
      return
    }

    const items = enabledItems()
    if (items.length === 0) return
    const current = items.findIndex((item) => item === event.target)
    let next: number
    switch (event.key) {
      case 'ArrowDown':
        next = (current + 1) % items.length
        break
      case 'ArrowUp':
        next = current <= 0 ? items.length - 1 : current - 1
        break
      case 'Home':
        next = 0
        break
      case 'End':
        next = items.length - 1
        break
      default:
        return
    }
    event.preventDefault()
    items[next]?.focus()
  }

  useEffect(() => {
    if (!open) return

    function handlePointerDown(event: MouseEvent) {
      if (containerRef.current && !containerRef.current.contains(event.target as Node)) {
        setOpen(false)
      }
    }

    document.addEventListener('mousedown', handlePointerDown)
    return () => {
      document.removeEventListener('mousedown', handlePointerDown)
    }
  }, [open])

  return (
    <div
      ref={containerRef}
      className="relative"
      onBlur={(event) => {
        if (!event.currentTarget.contains(event.relatedTarget)) setOpen(false)
      }}
    >
      <button
        ref={triggerRef}
        type="button"
        aria-label={t('tasks.menu', { title: taskTitle })}
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={() => setOpen((current) => !current)}
        onKeyDown={(event) => {
          if (event.key === 'ArrowDown') {
            event.preventDefault()
            if (open) (enabledItems()[0] ?? menuRef.current)?.focus()
            else setOpen(true)
          } else if (event.key === 'Escape' && open) {
            event.preventDefault()
            event.stopPropagation()
            closeAndRestoreFocus()
          }
        }}
        className="inline-flex min-h-11 min-w-11 items-center justify-center rounded-[8px] text-ink-soft hover:text-ink lg:min-h-9 lg:min-w-9"
      >
        <MoreHorizontal className="h-4 w-4" aria-hidden="true" />
      </button>

      {open && (
        <div
          ref={menuRef}
          role="menu"
          aria-label={t('tasks.menu', { title: taskTitle })}
          tabIndex={-1}
          onKeyDown={handleMenuKey}
          className="absolute right-0 z-20 mt-1 min-w-44 rounded-[8px] border border-line bg-surface p-1 shadow-md"
        >
          <button
            type="button"
            role="menuitem"
            tabIndex={-1}
            disabled={!canStartFiveMin || isPending}
            onClick={() => {
              closeAndRestoreFocus()
              onStartFiveMin()
            }}
            className="flex min-h-10 w-full items-center rounded-[6px] px-3 py-1.5 text-left text-[0.875rem] font-semibold text-ink hover:bg-ground disabled:opacity-45"
          >
            {t('tasks.startFiveMin')}
          </button>
        </div>
      )}
    </div>
  )
}
