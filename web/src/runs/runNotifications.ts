import type { Run, RunStatus } from '../api/runs'
import { formatFocusedSeconds } from '../lib/date'
import { isNativeApp, sendNativeNotification } from '../native'
import { intlLocale, t } from '../i18n'

export interface RunFinishedEvent {
  runId: string
  name: string
  status: RunStatus
  durationSeconds: number
  metrics: Record<string, number>
}

interface PersistedSeen {
  keys: string[]
  lastSeenAt: string | null
}

const STORAGE_KEY = 'focusflow:run-notifications:seen'
const MAX_SEEN_KEYS = 200
const MAX_LOOKBACK_MS = 24 * 60 * 60 * 1000
const MAX_NOTIFICATION_METRICS = 3

const metricNumberFormatter = new Intl.NumberFormat(intlLocale(), {
  maximumFractionDigits: 4,
})

function readState(): PersistedSeen {
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY)
    if (!raw) return { keys: [], lastSeenAt: null }
    const parsed = JSON.parse(raw) as Partial<PersistedSeen>
    const keys = Array.isArray(parsed.keys)
      ? parsed.keys.filter((item): item is string => typeof item === 'string').slice(-MAX_SEEN_KEYS)
      : []
    const lastSeenAt = typeof parsed.lastSeenAt === 'string' ? parsed.lastSeenAt : null
    return { keys, lastSeenAt }
  } catch {
    return { keys: [], lastSeenAt: null }
  }
}

function writeState(state: PersistedSeen): void {
  try {
    window.localStorage.setItem(
      STORAGE_KEY,
      JSON.stringify({
        keys: state.keys.slice(-MAX_SEEN_KEYS),
        lastSeenAt: state.lastSeenAt,
      }),
    )
  } catch {
    // Ignore storage failures (private mode / quota).
  }
}

export function formatMetricValue(value: unknown): string {
  return typeof value === 'number' && Number.isFinite(value)
    ? metricNumberFormatter.format(value)
    : String(value)
}

export function formatRunNotification(event: RunFinishedEvent): { title: string; body: string } {
  const title =
    event.status === 'FAILED'
      ? t('run.notify.failed')
      : event.status === 'LOST'
        ? t('run.notify.lost')
        : t('run.notify.done')
  const duration = formatFocusedSeconds(event.durationSeconds) || t('today.zeroMinutes')
  const parts = [event.name, duration]
  const numericEntries = Object.entries(event.metrics ?? {})
    .filter(([, value]) => typeof value === 'number' && Number.isFinite(value))
    .slice(0, MAX_NOTIFICATION_METRICS)
  for (const [key, value] of numericEntries) {
    parts.push(`${key} ${metricNumberFormatter.format(value)}`)
  }
  return {
    title,
    body: `${title}: ${parts.join(', ')}`,
  }
}

function deliverNotification(title: string, body: string): void {
  if (isNativeApp()) {
    void sendNativeNotification(title, body).catch(() => undefined)
    return
  }
  if (typeof window === 'undefined' || typeof Notification === 'undefined') return
  if (Notification.permission !== 'granted') return
  try {
    new Notification(title, { body })
  } catch {
    // Ignore environments where Notification constructor is unsupported.
  }
}

export function notifyRunFinishedIfUnseen(
  event: RunFinishedEvent,
  finishedAtIso?: string | null,
): boolean {
  const state = readState()
  const dedupeKey = `${event.runId}:${event.status}`
  const seen = new Set(state.keys)
  const timestamp = finishedAtIso ?? new Date().toISOString()
  const nextLastSeen =
    !state.lastSeenAt || Date.parse(timestamp) > Date.parse(state.lastSeenAt)
      ? timestamp
      : state.lastSeenAt

  if (seen.has(dedupeKey)) {
    if (nextLastSeen !== state.lastSeenAt) {
      writeState({ keys: state.keys, lastSeenAt: nextLastSeen })
    }
    return false
  }

  const nextKeys = [...state.keys, dedupeKey].slice(-MAX_SEEN_KEYS)
  writeState({ keys: nextKeys, lastSeenAt: nextLastSeen })
  const { title, body } = formatRunNotification(event)
  deliverNotification(title, body)
  return true
}

export function getFinishedSinceParam(nowMs = Date.now()): string {
  const state = readState()
  const floorMs = nowMs - MAX_LOOKBACK_MS
  if (!state.lastSeenAt) {
    const initial = new Date(nowMs).toISOString()
    writeState({ keys: state.keys, lastSeenAt: initial })
    return initial
  }
  const parsed = Date.parse(state.lastSeenAt)
  if (Number.isNaN(parsed) || parsed < floorMs) {
    return new Date(floorMs).toISOString()
  }
  return new Date(parsed).toISOString()
}

export function runToFinishedEvent(run: Run): RunFinishedEvent | null {
  if (run.status === 'RUNNING' || !run.finishedAt) return null
  const startMs = Date.parse(run.startedAt)
  const endMs = Date.parse(run.finishedAt)
  const durationSeconds =
    Number.isNaN(startMs) || Number.isNaN(endMs)
      ? 0
      : Math.max(0, Math.floor((endMs - startMs) / 1000))
  const metrics: Record<string, number> = {}
  for (const [key, value] of Object.entries(run.metrics ?? {})) {
    if (typeof value === 'number' && Number.isFinite(value)) {
      metrics[key] = value
      if (Object.keys(metrics).length === MAX_NOTIFICATION_METRICS) break
    }
  }
  return {
    runId: run.id,
    name: run.name,
    status: run.status,
    durationSeconds,
    metrics,
  }
}

export function resetRunNotificationState(): void {
  try {
    window.localStorage.removeItem(STORAGE_KEY)
  } catch {
    // Ignore storage failures.
  }
}
