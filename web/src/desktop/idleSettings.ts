import { idleConfig, isNativeApp } from '../native'

export const IDLE_THRESHOLD_STORAGE_KEY = 'focusflow.desktop.idleThresholdMinutes'

export type IdleThresholdMinutes = null | 5 | 10 | 15 | 30

export const IDLE_THRESHOLD_OPTIONS: ReadonlyArray<{
  value: string
  minutes: IdleThresholdMinutes
  label: string
}> = [
  { value: 'off', minutes: null, label: 'Kapalı' },
  { value: '5', minutes: 5, label: '5 dk' },
  { value: '10', minutes: 10, label: '10 dk' },
  { value: '15', minutes: 15, label: '15 dk' },
  { value: '30', minutes: 30, label: '30 dk' },
]

export const DEFAULT_IDLE_THRESHOLD_MINUTES: IdleThresholdMinutes = 10

export function parseIdleThresholdOption(raw: string | null | undefined): IdleThresholdMinutes {
  switch (raw) {
    case 'off':
      return null
    case '5':
      return 5
    case '10':
      return 10
    case '15':
      return 15
    case '30':
      return 30
    default:
      return DEFAULT_IDLE_THRESHOLD_MINUTES
  }
}

export function serializeIdleThresholdOption(minutes: IdleThresholdMinutes): string {
  return minutes === null ? 'off' : String(minutes)
}

export function readIdleThresholdMinutes(): IdleThresholdMinutes {
  try {
    return parseIdleThresholdOption(window.localStorage.getItem(IDLE_THRESHOLD_STORAGE_KEY))
  } catch {
    return DEFAULT_IDLE_THRESHOLD_MINUTES
  }
}

export function writeIdleThresholdMinutes(minutes: IdleThresholdMinutes): void {
  try {
    window.localStorage.setItem(
      IDLE_THRESHOLD_STORAGE_KEY,
      serializeIdleThresholdOption(minutes),
    )
  } catch {
    // Ignore storage quota errors.
  }
}

export function idleThresholdMinutesToSeconds(minutes: IdleThresholdMinutes): number | null {
  return minutes === null ? null : minutes * 60
}

export async function syncIdleThresholdToNative(
  minutes: IdleThresholdMinutes = readIdleThresholdMinutes(),
): Promise<void> {
  if (!isNativeApp()) return
  await idleConfig(idleThresholdMinutesToSeconds(minutes))
}
