import {
  BarChart3,
  CalendarDays,
  CheckSquare,
  Clock,
  History,
  Inbox,
  Moon,
  Pause,
  Play,
  Plus,
  Search,
  Settings,
  Sun,
  Target,
  type LucideIcon,
} from 'lucide-react'
import { useEffect, useId, useMemo, useRef, useState, type KeyboardEvent } from 'react'
import { useNavigate } from 'react-router'
import { useActiveTasksQuery } from '../api/queries'
import { t } from '../i18n'
import { useTimer, useTimerCommands } from '../timer/TimerProvider'
import { Kbd } from '../ui/Kbd'
import { useModalDialog } from '../ui/useModalDialog'
import { isMacPlatform } from './settingsShortcut'

type ShortcutKeyEvent = Pick<globalThis.KeyboardEvent, 'key' | 'metaKey' | 'ctrlKey' | 'altKey' | 'shiftKey'>

/** Cmd+K on macOS and Ctrl+K elsewhere open the command palette. */
export function isPaletteShortcut(event: ShortcutKeyEvent, mac: boolean): boolean {
  if (event.key.toLowerCase() !== 'k' || event.altKey || event.shiftKey) return false
  return mac ? event.metaKey && !event.ctrlKey : event.ctrlKey && !event.metaKey
}

export function paletteShortcutLabel(): string {
  return isMacPlatform() ? '⌘K' : 'Ctrl K'
}

interface Command {
  id: string
  label: string
  group: string
  icon: LucideIcon
  hint?: string
  run: () => void
}

/** Lower-cased, accent-folded text for matching (so "gorev" finds "Görevler"). */
function fold(text: string): string {
  return text
    .toLocaleLowerCase('tr')
    .normalize('NFD')
    .replace(/\p{Diacritic}/gu, '')
    .replace(/ı/g, 'i')
}

export interface CommandPaletteProps {
  open: boolean
  onClose: () => void
  onQuickAdd: () => void
}

/** ⌘K: jump to a page, run a timer action or start focus on a task by typing (design §2.6). */
export function CommandPalette({ open, onClose, onQuickAdd }: CommandPaletteProps) {
  if (!open) return null
  return <PaletteDialog onClose={onClose} onQuickAdd={onQuickAdd} />
}

function PaletteDialog({ onClose, onQuickAdd }: Omit<CommandPaletteProps, 'open'>) {
  const navigate = useNavigate()
  const dialogRef = useRef<HTMLDialogElement>(null)
  const bodyRef = useRef<HTMLDivElement>(null)
  const listId = useId()
  const [query, setQuery] = useState('')
  const [active, setActive] = useState(0)
  const { snapshot } = useTimer()
  const timer = useTimerCommands()
  const tasks = useActiveTasksQuery()

  useModalDialog(true, onClose, dialogRef, bodyRef)

  const commands = useMemo<Command[]>(() => {
    const go = (to: string) => () => { void navigate(to) }
    const pages = t('palette.groupPages')
    const actions = t('palette.groupActions')
    const list: Command[] = [
      { id: 'quick-add', label: t('shell.quickAdd'), group: actions, icon: Plus, hint: 'N', run: onQuickAdd },
    ]
    const status = snapshot?.status
    if (status === 'RUNNING') {
      list.push({ id: 'pause', label: t('timer.pause'), group: actions, icon: Pause, run: () => { void timer.pause() } })
    } else if (status === 'PAUSED') {
      list.push({ id: 'resume', label: t('timer.resume'), group: actions, icon: Play, run: () => { void timer.resume() } })
    } else {
      list.push({ id: 'focus-page', label: t('palette.startFocus'), group: actions, icon: Play, run: go('/focus') })
    }
    list.push(
      { id: 'close-day', label: t('dayClose.title'), group: actions, icon: Moon, run: go('/?review=day') },
      { id: 'nav-today', label: t('nav.today'), group: pages, icon: Sun, run: go('/') },
      { id: 'nav-focus', label: t('nav.focus'), group: pages, icon: Clock, run: go('/focus') },
      { id: 'nav-tasks', label: t('nav.tasks'), group: pages, icon: CheckSquare, run: go('/tasks') },
      { id: 'nav-inbox', label: t('nav.inbox'), group: pages, icon: Inbox, run: go('/inbox') },
      { id: 'nav-history', label: t('nav.history'), group: pages, icon: History, run: go('/history') },
      { id: 'nav-week', label: t('nav.week'), group: pages, icon: CalendarDays, run: go('/week') },
      { id: 'nav-insights', label: t('nav.insights'), group: pages, icon: BarChart3, run: go('/insights') },
      { id: 'nav-settings', label: t('nav.settings'), group: pages, icon: Settings, run: go('/settings') },
    )
    const taskGroup = t('palette.groupTasks')
    // During a focus session the Focus page ignores ?task=; move the running session instead.
    const focusActive = (status === 'RUNNING' || status === 'PAUSED') && snapshot?.phase === 'FOCUS'
    for (const task of tasks.data ?? []) {
      if (task.status === 'DONE') continue
      list.push({
        id: `task-${task.id}`,
        label: task.title,
        group: taskGroup,
        icon: Target,
        hint: t('palette.focusOnTask'),
        run: focusActive
          ? () => {
              if (snapshot?.taskId !== task.id) void timer.switchTask(task.id)
              void navigate('/focus')
            }
          : go(`/focus?task=${encodeURIComponent(task.id)}`),
      })
    }
    return list
  }, [navigate, onQuickAdd, snapshot?.status, snapshot?.phase, snapshot?.taskId, tasks.data, timer])

  const results = useMemo(() => {
    const needle = fold(query.trim())
    if (!needle) return commands.filter((command) => !command.id.startsWith('task-'))
    return commands.filter((command) => fold(command.label).includes(needle)).slice(0, 30)
  }, [commands, query])

  const activeIndex = Math.min(active, Math.max(0, results.length - 1))
  const activeOptionId = results[activeIndex] ? `${listId}-${results[activeIndex].id}` : undefined

  // Focus stays in the field, so the browser does not follow aria-activedescendant on its own.
  useEffect(() => {
    if (!activeOptionId) return
    document.getElementById(activeOptionId)?.scrollIntoView?.({ block: 'nearest' })
  }, [activeOptionId])

  function runAt(index: number) {
    const command = results[index]
    if (!command) return
    onClose()
    command.run()
  }

  function handleKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.key === 'ArrowDown') {
      event.preventDefault()
      setActive(results.length ? (activeIndex + 1) % results.length : 0)
    } else if (event.key === 'ArrowUp') {
      event.preventDefault()
      setActive(results.length ? (activeIndex - 1 + results.length) % results.length : 0)
    } else if (event.key === 'Enter') {
      event.preventDefault()
      runAt(activeIndex)
    }
  }

  return (
    <dialog
      ref={dialogRef}
      aria-modal="true"
      aria-label={t('palette.title')}
      tabIndex={-1}
      onCancel={(event) => {
        event.preventDefault()
        onClose()
      }}
      onMouseDown={(event) => {
        if (event.target === event.currentTarget) onClose()
      }}
      className="mx-auto mt-[12vh] w-[min(36rem,calc(100vw-2rem))] max-w-none overflow-hidden rounded-[16px] border border-line bg-surface p-0 text-ink shadow-xl backdrop:bg-ink/35"
    >
      <div ref={bodyRef}>
        <div className="flex items-center gap-3 border-b border-line px-4">
          <Search className="size-5 shrink-0 text-ink-faint" aria-hidden="true" />
          <input
            autoFocus
            role="combobox"
            aria-expanded="true"
            aria-controls={listId}
            aria-activedescendant={activeOptionId}
            aria-label={t('palette.title')}
            placeholder={t('palette.placeholder')}
            value={query}
            onChange={(event) => {
              setQuery(event.target.value)
              setActive(0)
            }}
            onKeyDown={handleKeyDown}
            className="h-14 min-w-0 flex-1 border-0 bg-transparent p-0 text-[1rem] shadow-none outline-none focus:ring-0"
          />
          <Kbd>Esc</Kbd>
        </div>
        <ul id={listId} role="listbox" aria-label={t('palette.results')} className="max-h-[min(24rem,60vh)] overflow-y-auto p-2">
          {results.length === 0 && (
            <li role="presentation" className="px-3 py-6 text-center text-[0.875rem] text-ink-soft">
              {t('palette.empty')}
            </li>
          )}
          {results.map((command, index) => {
            const showGroup = index === 0 || results[index - 1]?.group !== command.group
            const Icon = command.icon
            const selected = index === activeIndex
            return (
              <li key={command.id} role="presentation">
                {showGroup && (
                  <p aria-hidden="true" className="px-3 pt-2 pb-1 text-[0.6875rem] font-bold tracking-[0.06em] text-ink-faint uppercase">
                    {command.group}
                  </p>
                )}
                <div
                  id={`${listId}-${command.id}`}
                  role="option"
                  aria-selected={selected}
                  onMouseMove={() => setActive(index)}
                  onMouseDown={(event) => event.preventDefault()}
                  onClick={() => runAt(index)}
                  className={`flex min-h-10 cursor-pointer items-center gap-3 rounded-[8px] px-3 text-[0.9375rem] ${
                    selected ? 'bg-hema-soft text-hema' : 'text-ink'
                  }`}
                >
                  <Icon className="size-[17px] shrink-0" aria-hidden="true" />
                  <span className="min-w-0 flex-1 truncate">{command.label}</span>
                  {command.hint && <span className="shrink-0 text-[0.75rem] text-ink-faint">{command.hint}</span>}
                </div>
              </li>
            )
          })}
        </ul>
      </div>
    </dialog>
  )
}
