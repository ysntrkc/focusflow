import { Maximize2, Pause, Play, X } from 'lucide-react'
import { useEffect, useState } from 'react'
import type { MiniAction, MiniStatePayload } from '../native/types'
import {
  closeMiniWindow,
  getMiniSnapshot,
  listenMiniState,
  openMainWindow,
  sendMiniAction,
} from './bridge'
import { t } from '../i18n'

const INITIAL_MINI_STATE: MiniStatePayload = {
  status: 'IDLE',
  phase: 'FOCUS',
  mode: 'TIMED',
  sessionId: null,
  endsAtEpochMs: null,
  segmentStartedAtEpochMs: null,
  focusedBeforeMs: null,
  pausedRemainingMs: null,
  focusMinutes: null,
  taskTitle: null,
  display: t('mini.ready'),
  revision: -1,
}

function getPhaseDotClass(state: MiniStatePayload): string {
  if (state.status === 'IDLE') return 'bg-ink-soft/45'
  if (state.status === 'PAUSED') return 'bg-dab'
  return state.phase === 'FOCUS' ? 'bg-hema' : 'bg-eosin'
}

function getDisplayColorClass(state: MiniStatePayload): string {
  if (state.status === 'IDLE') return 'text-ink'
  if (state.status === 'PAUSED') return 'text-ink-soft'
  return state.phase === 'FOCUS' ? 'text-hema' : 'text-eosin'
}

function getSubtitle(state: MiniStatePayload): string {
  if (state.status === 'IDLE') return ''
  const trimmed = state.taskTitle?.trim()
  if (trimmed) return trimmed
  switch (state.phase) {
    case 'FOCUS':
      return state.mode === 'FLOW' ? t('mini.flow') : t('mini.freeFocus')
    case 'SHORT_BREAK':
      return t('mini.shortBreak')
    case 'LONG_BREAK':
      return t('mini.longBreak')
  }
}

function getPrimaryAction(state: MiniStatePayload): { label: string; action: MiniAction; pause: boolean } {
  switch (state.status) {
    case 'IDLE':
      return { label: t('mini.focus'), action: 'start-focus', pause: false }
    case 'RUNNING':
      return { label: t('mini.pause'), action: 'pause', pause: true }
    case 'PAUSED':
      return { label: t('mini.resume'), action: 'resume', pause: false }
  }
}

function getPrimaryButtonClass(state: MiniStatePayload): string {
  if (state.status === 'RUNNING' && state.phase !== 'FOCUS') return 'bg-eosin text-hema-ink'
  return 'bg-hema text-hema-ink'
}

export function MiniTimer() {
  const [state, setState] = useState<MiniStatePayload>(INITIAL_MINI_STATE)

  useEffect(() => {
    let active = true
    let unlisten: (() => void) | null = null

    const applyIncoming = (incoming: MiniStatePayload) => {
      if (!active) return
      setState((prev) => (incoming.revision > prev.revision ? incoming : prev))
    }

    async function boot() {
      try {
        // Subscribe to mini-state before reading the snapshot so updates in flight are not missed.
        const fn = await listenMiniState(applyIncoming)
        if (!active) {
          fn()
          return
        }
        unlisten = fn
      } catch {
        // Continue to snapshot attempt even if listener setup fails in restricted environments.
      }

      try {
        const snapshot = await getMiniSnapshot()
        if (snapshot) {
          applyIncoming(snapshot)
        }
      } catch {
        // Keep the current state if snapshot fetch fails.
      }
    }

    void boot()

    return () => {
      active = false
      if (unlisten) {
        unlisten()
        unlisten = null
      }
    }
  }, [])

  const primary = getPrimaryAction(state)
  const subtitle = getSubtitle(state)
  const isBreak = state.status !== 'IDLE' && state.phase !== 'FOCUS'
  const washClass = state.status === 'IDLE'
    ? 'bg-surface'
    : isBreak
      ? 'timer-wash timer-wash-break'
      : 'timer-wash timer-wash-focus'

  return (
    <div
      data-tauri-drag-region
      className={`group flex h-screen w-screen select-none items-center gap-3 overflow-hidden rounded-[14px] border border-line py-2 pl-3.5 pr-2 text-ink ${washClass}`}
    >
      <div data-tauri-drag-region className="flex min-w-0 flex-1 flex-col justify-center gap-1">
        <div data-tauri-drag-region className="flex min-w-0 items-center gap-2">
          <span
            data-tauri-drag-region
            aria-hidden="true"
            className={`h-2 w-2 shrink-0 rounded-full ${getPhaseDotClass(state)}`}
          />
          <span
            data-tauri-drag-region
            className={`duration-num truncate font-semibold leading-none tracking-tight ${state.display.length > 6 ? 'text-[1.25rem]' : 'text-[1.625rem]'} ${getDisplayColorClass(state)}`}
          >
            {state.display}
          </span>
        </div>
        {subtitle && (
          <p
            data-tauri-drag-region
            title={subtitle}
            className="truncate pl-4 text-[0.75rem] font-medium leading-4 text-ink-soft"
          >
            {subtitle}
          </p>
        )}
      </div>

      <button
        type="button"
        aria-label={primary.label}
        title={primary.label}
        onClick={() => { void sendMiniAction(primary.action).catch(() => undefined) }}
        className={`inline-flex h-10 w-10 shrink-0 items-center justify-center rounded-full shadow-sm hover:opacity-90 ${getPrimaryButtonClass(state)}`}
      >
        {primary.pause
          ? <Pause className="h-4 w-4" fill="currentColor" aria-hidden="true" />
          : <Play className="ml-0.5 h-4 w-4" fill="currentColor" aria-hidden="true" />}
      </button>

      <div className="flex shrink-0 flex-col gap-1 opacity-55 transition-opacity group-hover:opacity-100">
        <button
          type="button"
          aria-label={t('common.close')}
          title={t('common.close')}
          onClick={() => { void closeMiniWindow().catch(() => undefined) }}
          className="inline-flex h-6 w-6 items-center justify-center rounded-[6px] text-ink-soft hover:bg-ground hover:text-ink"
        >
          <X className="h-3.5 w-3.5" aria-hidden="true" />
        </button>
        <button
          type="button"
          aria-label={t('mini.open')}
          title={t('mini.openApp')}
          onClick={() => { void openMainWindow().catch(() => undefined) }}
          className="inline-flex h-6 w-6 items-center justify-center rounded-[6px] text-ink-soft hover:bg-ground hover:text-ink"
        >
          <Maximize2 className="h-3.5 w-3.5" aria-hidden="true" />
        </button>
      </div>
    </div>
  )
}
