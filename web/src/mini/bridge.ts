import { invoke } from '@tauri-apps/api/core'
import { listen, type UnlistenFn } from '@tauri-apps/api/event'
import type { MiniAction, MiniStatePayload } from '../native/types'

function isMiniStatePayload(value: unknown): value is MiniStatePayload {
  if (!value || typeof value !== 'object') return false
  const record = value as Record<string, unknown>
  return (
    (record.status === 'IDLE' || record.status === 'RUNNING' || record.status === 'PAUSED')
    && (record.phase === 'FOCUS' || record.phase === 'SHORT_BREAK' || record.phase === 'LONG_BREAK')
    && typeof record.display === 'string'
    && typeof record.revision === 'number'
    && Number.isFinite(record.revision)
  )
}

export async function listenMiniState(
  handler: (payload: MiniStatePayload) => void,
): Promise<UnlistenFn> {
  return listen<unknown>('mini-state', (event) => {
    if (isMiniStatePayload(event.payload)) {
      handler(event.payload)
    }
  })
}

export async function getMiniSnapshot(): Promise<MiniStatePayload | null> {
  const payload = await invoke<unknown>('mini_snapshot')
  return isMiniStatePayload(payload) ? payload : null
}

export function sendMiniAction(action: MiniAction): Promise<void> {
  return invoke<void>('mini_action', { action })
}

export function openMainWindow(): Promise<void> {
  return invoke<void>('mini_open_main')
}

export function closeMiniWindow(): Promise<void> {
  return invoke<void>('mini_close')
}
