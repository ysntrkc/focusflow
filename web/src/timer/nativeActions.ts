import { defaultUserSettings, type UserSettings } from '../api/phase1'
import type { TimerSnapshot } from '../api/timer'
import type { ShortcutAction, TrayAction, TrayStatePayload } from '../native'
import { computeClosedFocusedMs, computeRemainingMs, serverInstantToLocalEpochMs } from './clock'

export interface NativeTimerCommand {
  type: 'START' | 'PAUSE' | 'RESUME' | 'DISCARD'
  phase?: 'FOCUS'
  durationSeconds?: number
  expectedVersion?: number
  expectedSessionId?: string | null
}

export function isExpiredRunningSnapshot(
  snapshot: TimerSnapshot | undefined,
  nowMs?: number,
): boolean {
  if (!snapshot || snapshot.status !== 'RUNNING' || !snapshot.endsAt) {
    return false
  }
  return computeRemainingMs(snapshot, nowMs) <= 0
}

export function idleTrayState(): TrayStatePayload {
  return {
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
  }
}

export function buildTrayStatePayload(
  snapshot: TimerSnapshot | undefined,
  taskTitle: string | null,
  focusMinutes?: number | null,
): TrayStatePayload {
  const normalizedFocusMinutes = focusMinutes ?? null
  if (!snapshot || snapshot.status === 'IDLE') {
    return {
      status: 'IDLE',
      phase: snapshot?.phase ?? 'FOCUS',
      mode: 'TIMED',
      sessionId: null,
      endsAtEpochMs: null,
      segmentStartedAtEpochMs: null,
      focusedBeforeMs: null,
      pausedRemainingMs: null,
      focusMinutes: normalizedFocusMinutes,
      taskTitle: null,
    }
  }

  const mode = snapshot.mode ?? 'TIMED'
  const isFlow = mode === 'FLOW' && snapshot.phase === 'FOCUS'
  const closedMs = isFlow ? computeClosedFocusedMs(snapshot) : null

  if (snapshot.status === 'RUNNING') {
    return {
      status: 'RUNNING',
      phase: snapshot.phase,
      mode,
      sessionId: snapshot.sessionId,
      endsAtEpochMs: snapshot.endsAt ? serverInstantToLocalEpochMs(snapshot.endsAt) : null,
      segmentStartedAtEpochMs: snapshot.segmentStartedAt
        ? serverInstantToLocalEpochMs(snapshot.segmentStartedAt)
        : null,
      focusedBeforeMs: closedMs,
      pausedRemainingMs: null,
      focusMinutes: normalizedFocusMinutes,
      taskTitle,
    }
  }

  const pausedMs = snapshot.pausedRemainingMillis !== null
    ? Math.max(0, Math.round(snapshot.pausedRemainingMillis))
    : snapshot.pausedRemainingSeconds !== null
      ? Math.max(0, snapshot.pausedRemainingSeconds * 1000)
      : null

  const pausedFocusedBeforeMs = isFlow
    ? (closedMs && closedMs > 0 ? closedMs : Math.max(0, snapshot.focusedSeconds * 1000))
    : null

  return {
    status: 'PAUSED',
    phase: snapshot.phase,
    mode,
    sessionId: snapshot.sessionId,
    endsAtEpochMs: null,
    segmentStartedAtEpochMs: null,
    focusedBeforeMs: pausedFocusedBeforeMs,
    pausedRemainingMs: pausedMs,
    focusMinutes: normalizedFocusMinutes,
    taskTitle,
  }
}

export function mapTrayActionToCommand(
  action: TrayAction,
  snapshot: TimerSnapshot | undefined,
  settings: Pick<UserSettings, 'focusMinutes'> | undefined,
  nowMs?: number,
): NativeTimerCommand | null {
  if (!snapshot) return null
  const focusSeconds = (settings?.focusMinutes ?? defaultUserSettings.focusMinutes) * 60
  const effectiveStatus = isExpiredRunningSnapshot(snapshot, nowMs) ? 'IDLE' : snapshot.status

  switch (action) {
    case 'start-focus':
      if (effectiveStatus !== 'IDLE') return null
      return { type: 'START', phase: 'FOCUS', durationSeconds: focusSeconds }
    case 'pause':
      if (effectiveStatus !== 'RUNNING') return null
      return { type: 'PAUSE' }
    case 'resume':
      if (effectiveStatus !== 'PAUSED') return null
      return { type: 'RESUME' }
    case 'skip-break':
      if (
        effectiveStatus === 'IDLE'
        || (snapshot.phase !== 'SHORT_BREAK' && snapshot.phase !== 'LONG_BREAK')
      ) {
        return null
      }
      return {
        type: 'DISCARD',
        expectedSessionId: snapshot.sessionId,
        expectedVersion: snapshot.version,
      }
    case 'capture':
      return null
  }
}

export function mapShortcutToCommand(
  action: ShortcutAction,
  snapshot: TimerSnapshot | undefined,
  settings: Pick<UserSettings, 'focusMinutes'> | undefined,
  nowMs?: number,
): NativeTimerCommand | null {
  if (action !== 'toggle' || !snapshot) return null
  const focusSeconds = (settings?.focusMinutes ?? defaultUserSettings.focusMinutes) * 60
  const effectiveStatus = isExpiredRunningSnapshot(snapshot, nowMs) ? 'IDLE' : snapshot.status

  switch (effectiveStatus) {
    case 'IDLE':
      return { type: 'START', phase: 'FOCUS', durationSeconds: focusSeconds }
    case 'RUNNING':
      return { type: 'PAUSE' }
    case 'PAUSED':
      return { type: 'RESUME' }
  }
}
