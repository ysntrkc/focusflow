import type { TimerMode, TimerPhase, TimerSnapshot } from '../api/timer'
import { t } from '../i18n'

const MAX_OFFSET_SAMPLES = 5

let offsetSamples: number[] = []
let cachedMedianOffsetMs = 0
let resyncPending = false

function computeMedian(values: readonly number[]): number {
  if (values.length === 0) return 0
  const sorted = [...values].sort((a, b) => a - b)
  const mid = Math.floor(sorted.length / 2)
  if (sorted.length % 2 === 1) {
    return sorted[mid]!
  }
  return Math.round((sorted[mid - 1]! + sorted[mid]!) / 2)
}

export function monotonicNowMs(): number {
  if (typeof performance !== 'undefined' && typeof performance.now === 'function') {
    const origin = typeof performance.timeOrigin === 'number' && Number.isFinite(performance.timeOrigin)
      ? performance.timeOrigin
      : 0
    return origin + performance.now()
  }
  return Date.now()
}

export function serverNow(clientMonotonicMs: number = monotonicNowMs()): number {
  if (offsetSamples.length === 0) {
    return Date.now()
  }
  // Whole milliseconds: instants travel as ISO strings with millisecond precision, and the server
  // rejects exact paused remainders with more than three decimals.
  return Math.round(clientMonotonicMs + cachedMedianOffsetMs)
}

export function markClockResyncPending(): void {
  resyncPending = true
}

export function recordServerTimeSample(
  serverTime: string,
  clientMonotonicMs: number = monotonicNowMs(),
  options?: { replace?: boolean },
): number {
  const serverMs = Date.parse(serverTime)
  if (Number.isNaN(serverMs)) return cachedMedianOffsetMs

  const sample = serverMs - clientMonotonicMs
  if (options?.replace || resyncPending) {
    resyncPending = false
    offsetSamples = [sample]
  } else {
    offsetSamples = [...offsetSamples.slice(-(MAX_OFFSET_SAMPLES - 1)), sample]
  }
  cachedMedianOffsetMs = computeMedian(offsetSamples)
  return cachedMedianOffsetMs
}

export function getClockOffsetMs(): number {
  return cachedMedianOffsetMs
}

export function resetClockOffset(): void {
  offsetSamples = []
  cachedMedianOffsetMs = 0
  resyncPending = false
}

export function serverInstantToLocalEpochMs(isoInstant: string): number | null {
  const serverMs = Date.parse(isoInstant)
  if (Number.isNaN(serverMs)) return null
  return Math.round(Date.now() + (serverMs - serverNow()))
}

export function computeRemainingMs(
  snapshot: TimerSnapshot,
  nowMs?: number,
  offsetMs?: number,
): number {
  if (snapshot.status === 'RUNNING' && snapshot.endsAt) {
    const endsAtMs = Date.parse(snapshot.endsAt)
    if (Number.isNaN(endsAtMs)) return 0
    const currentServerMs = nowMs !== undefined
      ? nowMs + (offsetMs ?? (offsetSamples.length > 0 ? cachedMedianOffsetMs : 0))
      : offsetMs !== undefined
        ? monotonicNowMs() + offsetMs
        : serverNow()
    return Math.max(0, endsAtMs - currentServerMs)
  }
  if (snapshot.status === 'PAUSED' && snapshot.pausedRemainingSeconds !== null) {
    return Math.max(0, snapshot.pausedRemainingSeconds * 1000)
  }
  return 0
}

export function computeRemainingSeconds(
  snapshot: TimerSnapshot,
  nowMs?: number,
  offsetMs?: number,
): number {
  if (snapshot.status === 'PAUSED' && snapshot.pausedRemainingSeconds !== null) {
    return Math.max(0, snapshot.pausedRemainingSeconds)
  }
  if (snapshot.status === 'RUNNING') {
    return Math.ceil(computeRemainingMs(snapshot, nowMs, offsetMs) / 1000)
  }
  return 0
}

export function isFlowFocus(snapshot: Pick<TimerSnapshot, 'mode' | 'phase'> | undefined): boolean {
  return Boolean(snapshot && snapshot.mode === 'FLOW' && snapshot.phase === 'FOCUS')
}

export function computeClosedFocusedMs(snapshot: Pick<TimerSnapshot, 'segments'>): number {
  let total = 0
  for (const segment of snapshot.segments) {
    const startMs = Date.parse(segment.startedAt)
    const endMs = Date.parse(segment.endedAt)
    if (!Number.isNaN(startMs) && !Number.isNaN(endMs) && endMs > startMs) {
      total += endMs - startMs
    }
  }
  return total
}

export function computeFlowElapsedMs(
  snapshot: TimerSnapshot,
  nowMs?: number,
  offsetMs?: number,
): number {
  const closedMs = computeClosedFocusedMs(snapshot)
  if (snapshot.status === 'RUNNING') {
    const currentServerMs = nowMs !== undefined
      ? nowMs + (offsetMs ?? (offsetSamples.length > 0 ? cachedMedianOffsetMs : 0))
      : offsetMs !== undefined
        ? monotonicNowMs() + offsetMs
        : serverNow()
    const endsAtMs = snapshot.endsAt ? Date.parse(snapshot.endsAt) : Number.NaN
    const effectiveNowMs = !Number.isNaN(endsAtMs) ? Math.min(currentServerMs, endsAtMs) : currentServerMs
    const segStartMs = snapshot.segmentStartedAt ? Date.parse(snapshot.segmentStartedAt) : Number.NaN
    const openMs = !Number.isNaN(segStartMs) ? Math.max(0, effectiveNowMs - segStartMs) : 0
    return closedMs + openMs
  }
  if (snapshot.status === 'PAUSED') {
    return closedMs > 0 ? closedMs : Math.max(0, snapshot.focusedSeconds * 1000)
  }
  return 0
}

export function computeFlowElapsedSeconds(
  snapshot: TimerSnapshot,
  nowMs?: number,
  offsetMs?: number,
): number {
  return Math.floor(computeFlowElapsedMs(snapshot, nowMs, offsetMs) / 1000)
}

export function flowNudgeThreshold(elapsedMs: number, focusMinutes: number): number | null {
  const first = focusMinutes > 0 ? focusMinutes : 25
  const firstMs = first * 60_000
  if (elapsedMs < firstMs) return null
  const extraSteps = Math.floor((elapsedMs - firstMs) / (25 * 60_000))
  return first + extraSteps * 25
}

export function phaseLabel(phase: TimerPhase): string {
  switch (phase) {
    case 'FOCUS':
      return t('timer.focus')
    case 'SHORT_BREAK':
      return t('timer.shortBreak')
    case 'LONG_BREAK':
      return t('timer.longBreak')
  }
}

export function modePhaseLabel(phase: TimerPhase, mode?: TimerMode): string {
  if (mode === 'FLOW' && phase === 'FOCUS') return t('timer.flow')
  return phaseLabel(phase)
}
