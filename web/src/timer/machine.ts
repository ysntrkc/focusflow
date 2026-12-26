import type {
  LiveState,
  SegmentResponse,
  SessionOutcome,
  TimerCommand,
  TimerMode,
  TimerPhase,
  TimerSnapshot,
  TimerStatus,
} from '../api/timer'

export const MAX_SEGMENTS = 100
export const MINIMUM_FOCUS_MS = 60_000
export const ATTENDANCE_WINDOW_MS = 120_000
export const FLOW_CAP_SECONDS = 10_800
export const MIN_SUGGESTED_BREAK_SECONDS = 300
export const MAX_SUGGESTED_BREAK_SECONDS = 1_800
/** A focus that starts this long after the last one begins a new long-break cycle. */
export const CYCLE_IDLE_LIMIT_MS = 7_200_000

export interface ActiveSession {
  id: string
  startedAtMs: number
  taskId: string | null
  segmentStartedAtMs: number | null
  closedSegments: readonly SegmentResponse[]
  intent: string | null
  longBreakEvery: number
}

export interface TimerMachineState {
  version: number
  status: TimerStatus
  phase: TimerPhase
  mode: TimerMode
  active: ActiveSession | null
  endsAtMs: number | null
  pausedRemainingMs: number | null
  cycleIndex: number
  suggestedNextPhase: TimerPhase
  suggestedBreakSeconds: number | null
  lastCompletedSessionId: string | null
  lastFocusedAtMs: number | null
  lastSeenAtMs: number | null
  lastCommandAtMs: number | null
}

export interface StoredSession {
  id: string
  startedAt: string
  endedAt: string
  outcome: SessionOutcome
  mode: TimerMode
  intent: string | null
  segments: SegmentResponse[]
  attendedUntil: string | null
  focusedSeconds: number
}

export type MachineDecision =
  | 'UNCHANGED'
  | 'APPLIED'
  | 'CONFLICT'
  | 'SEGMENT_LIMIT'
  | 'INVALID_EXCLUDE'
  | 'DURATION_REQUIRED'
  | 'FLOW_DURATION'
  | 'FLOW_EXTEND'
  | 'BUSINESS_RULE_VIOLATION'

export interface MachineResult {
  state: TimerMachineState
  decision: MachineDecision
  storedSession: StoredSession | null
}

export function formatInstant(ms: number): string {
  return new Date(ms).toISOString().replace(/\.000Z$/, 'Z')
}

export function parseInstant(iso: string): number {
  return Date.parse(iso)
}

export function initialTimerState(): TimerMachineState {
  return {
    version: 0,
    status: 'IDLE',
    phase: 'FOCUS',
    mode: 'TIMED',
    active: null,
    endsAtMs: null,
    pausedRemainingMs: null,
    cycleIndex: 0,
    suggestedNextPhase: 'FOCUS',
    suggestedBreakSeconds: null,
    lastCompletedSessionId: null,
    lastFocusedAtMs: null,
    lastSeenAtMs: null,
    lastCommandAtMs: null,
  }
}

export function stateFromSnapshot(
  snapshot: TimerSnapshot,
  fallbackNowMs: number = Date.now(),
  lastSeenAtMs: number | null = null,
): TimerMachineState {
  const mode: TimerMode = snapshot.mode ?? 'TIMED'
  const suggestedBreakSeconds = snapshot.suggestedBreakSeconds ?? null
  // Snapshots cached by an older version lack the field.
  const lastFocusedAtMs = snapshot.lastFocusedAt ? parseInstant(snapshot.lastFocusedAt) : null

  if (snapshot.status === 'IDLE') {
    return {
      version: snapshot.version,
      status: 'IDLE',
      phase: snapshot.phase,
      mode: 'TIMED',
      active: null,
      endsAtMs: null,
      pausedRemainingMs: null,
      cycleIndex: snapshot.cycleIndex,
      suggestedNextPhase: snapshot.suggestedNextPhase,
      suggestedBreakSeconds,
      lastCompletedSessionId: snapshot.lastCompletedSessionId,
      lastFocusedAtMs,
      lastSeenAtMs: null,
      lastCommandAtMs: null,
    }
  }

  const parsedStartedAt = snapshot.startedAt ? parseInstant(snapshot.startedAt) : Number.NaN
  const startedAtMs = Number.isNaN(parsedStartedAt) ? fallbackNowMs : parsedStartedAt

  const parsedSegmentStart = snapshot.segmentStartedAt
    ? parseInstant(snapshot.segmentStartedAt)
    : Number.NaN
  const segmentStartedAtMs = !Number.isNaN(parsedSegmentStart)
    ? parsedSegmentStart
    : snapshot.status === 'RUNNING' && snapshot.phase === 'FOCUS'
      ? startedAtMs
      : null

  const parsedEndsAt = snapshot.endsAt ? parseInstant(snapshot.endsAt) : Number.NaN
  const endsAtMs = snapshot.status === 'RUNNING' && !Number.isNaN(parsedEndsAt)
    ? parsedEndsAt
    : null

  // Prefer the exact remainder; the seconds field is rounded up for display.
  const pausedRemainingMs = snapshot.status !== 'PAUSED'
    ? null
    : snapshot.pausedRemainingMillis ?? (snapshot.pausedRemainingSeconds !== null
      ? snapshot.pausedRemainingSeconds * 1000
      : null)

  const parsedServerTime = parseInstant(snapshot.serverTime)
  const effectiveSeenAt = snapshot.status === 'RUNNING'
    ? (lastSeenAtMs ?? (!Number.isNaN(parsedServerTime) ? parsedServerTime : fallbackNowMs))
    : null

  return {
    version: snapshot.version,
    status: snapshot.status,
    phase: snapshot.phase,
    mode,
    active: {
      id: snapshot.sessionId ?? '',
      startedAtMs,
      taskId: snapshot.taskId,
      segmentStartedAtMs,
      closedSegments: snapshot.segments ? [...snapshot.segments] : [],
      intent: snapshot.intent,
      longBreakEvery: snapshot.longBreakEvery ?? 4,
    },
    endsAtMs,
    pausedRemainingMs,
    cycleIndex: snapshot.cycleIndex,
    suggestedNextPhase: snapshot.suggestedNextPhase,
    suggestedBreakSeconds,
    lastCompletedSessionId: snapshot.lastCompletedSessionId,
    lastFocusedAtMs,
    lastSeenAtMs: effectiveSeenAt,
    lastCommandAtMs: segmentStartedAtMs ?? startedAtMs,
  }
}

export function totalSegmentsDurationMs(segments: readonly SegmentResponse[]): number {
  let total = 0
  for (const segment of segments) {
    total += parseInstant(segment.endedAt) - parseInstant(segment.startedAt)
  }
  return total
}

export function segmentsAt(active: ActiveSession, atMs: number): SegmentResponse[] {
  if (active.segmentStartedAtMs === null || atMs <= active.segmentStartedAtMs) {
    return [...active.closedSegments]
  }
  return [
    ...active.closedSegments,
    {
      taskId: active.taskId,
      startedAt: formatInstant(active.segmentStartedAtMs),
      endedAt: formatInstant(atMs),
    },
  ]
}

export function seenAt(state: TimerMachineState, nowMs: number): TimerMachineState {
  if (state.status !== 'RUNNING' || (state.lastSeenAtMs !== null && nowMs <= state.lastSeenAtMs)) {
    return state
  }
  return {
    ...state,
    lastSeenAtMs: nowMs,
  }
}

function transition(
  state: TimerMachineState,
  nextStatus: TimerStatus,
  nextPhase: TimerPhase,
  nextMode: TimerMode,
  nextActive: ActiveSession | null,
  nextEndMs: number | null,
  nextRemainingMs: number | null,
  nextLastCommandAtMs: number | null,
): TimerMachineState {
  return {
    version: state.version + 1,
    status: nextStatus,
    phase: nextPhase,
    mode: nextMode,
    active: nextActive,
    endsAtMs: nextEndMs,
    pausedRemainingMs: nextRemainingMs,
    cycleIndex: state.cycleIndex,
    suggestedNextPhase: state.suggestedNextPhase,
    suggestedBreakSeconds: null,
    lastCompletedSessionId: state.lastCompletedSessionId,
    lastFocusedAtMs: state.lastFocusedAtMs,
    lastSeenAtMs: state.lastSeenAtMs,
    lastCommandAtMs: nextLastCommandAtMs,
  }
}

function endTimer(
  state: TimerMachineState,
  nextCycleIndex: number,
  suggestion: TimerPhase,
  suggestedBreakSeconds: number | null,
  lastCompleted: string | null,
  lastFocusedAtMs: number | null,
): TimerMachineState {
  return {
    version: state.version + 1,
    status: 'IDLE',
    phase: state.phase,
    mode: 'TIMED',
    active: null,
    endsAtMs: null,
    pausedRemainingMs: null,
    cycleIndex: nextCycleIndex,
    suggestedNextPhase: suggestion,
    suggestedBreakSeconds,
    lastCompletedSessionId: lastCompleted,
    lastFocusedAtMs,
    lastSeenAtMs: null,
    lastCommandAtMs: null,
  }
}

function switchSegment(
  active: ActiveSession,
  nextTask: string | null,
  atMs: number,
  nextStartMs: number | null,
): ActiveSession | null {
  const closed = segmentsAt(active, atMs)
  let adjustedStart = nextStartMs
  if (adjustedStart !== null) {
    if (closed.length >= MAX_SEGMENTS) {
      return null
    }
    const lastClosed = closed[closed.length - 1]
    if (lastClosed) {
      const lastEndedMs = parseInstant(lastClosed.endedAt)
      if (lastEndedMs > adjustedStart) {
        adjustedStart = lastEndedMs
      }
    }
    if (active.segmentStartedAtMs !== null && active.segmentStartedAtMs > adjustedStart) {
      adjustedStart = active.segmentStartedAtMs
    }
  }
  return {
    id: active.id,
    startedAtMs: active.startedAtMs,
    taskId: nextTask,
    segmentStartedAtMs: adjustedStart,
    closedSegments: closed,
    intent: active.intent,
    longBreakEvery: active.longBreakEvery,
  }
}

function discard(state: TimerMachineState): MachineResult {
  return {
    state: endTimer(state, state.cycleIndex, 'FOCUS', null, state.lastCompletedSessionId, state.lastFocusedAtMs),
    decision: 'APPLIED',
    storedSession: null,
  }
}

export function computeSuggestedBreakSeconds(focusedSeconds: number): number {
  const rounded = Math.floor((focusedSeconds + 2) / 5)
  return Math.min(MAX_SUGGESTED_BREAK_SECONDS, Math.max(MIN_SUGGESTED_BREAK_SECONDS, rounded))
}

function finish(
  state: TimerMachineState,
  endedAtMs: number,
  outcome: SessionOutcome,
  attendedUntilMs: number | null,
): MachineResult {
  if (!state.active) {
    return { state, decision: 'CONFLICT', storedSession: null }
  }
  const segments = segmentsAt(state.active, endedAtMs)
  const totalMs = totalSegmentsDurationMs(segments)
  if (state.phase !== 'FOCUS' || totalMs < MINIMUM_FOCUS_MS) {
    return discard(state)
  }

  const cycle = state.cycleIndex + 1
  const lastFocusedAtMs = parseInstant(segments[segments.length - 1]!.endedAt)
  const active = state.active
  const suggestion: TimerPhase = cycle % active.longBreakEvery === 0 ? 'LONG_BREAK' : 'SHORT_BREAK'
  const focusedSeconds = Math.floor(totalMs / 1000)
  const suggestedBreakSeconds = state.mode === 'FLOW'
    ? computeSuggestedBreakSeconds(focusedSeconds)
    : null
  return {
    state: endTimer(state, cycle, suggestion, suggestedBreakSeconds, active.id, lastFocusedAtMs),
    decision: 'APPLIED',
    storedSession: {
      id: active.id,
      startedAt: formatInstant(active.startedAtMs),
      endedAt: formatInstant(endedAtMs),
      outcome,
      mode: state.mode,
      intent: active.intent,
      segments,
      attendedUntil: attendedUntilMs === null ? null : formatInstant(attendedUntilMs),
      focusedSeconds,
    },
  }
}

export function expireTimer(state: TimerMachineState, nowMs: number): MachineResult {
  if (state.status === 'RUNNING' && state.endsAtMs !== null && state.endsAtMs <= nowMs) {
    if (state.mode === 'FLOW') {
      const cutoff =
        state.lastCommandAtMs
        ?? state.active?.segmentStartedAtMs
        ?? state.active?.startedAtMs
        ?? state.endsAtMs
      return finish(state, state.endsAtMs, 'AUTO_COMPLETED', cutoff)
    }
    const cutoffThreshold = state.endsAtMs - ATTENDANCE_WINDOW_MS
    const attendedUntilMs =
      state.lastSeenAtMs !== null && state.lastSeenAtMs < cutoffThreshold
        ? state.lastSeenAtMs
        : null
    const outcome: SessionOutcome = attendedUntilMs === null ? 'COMPLETED' : 'AUTO_COMPLETED'
    return finish(state, state.endsAtMs, outcome, attendedUntilMs)
  }
  return { state, decision: 'UNCHANGED', storedSession: null }
}

function canApply(state: TimerMachineState, command: TimerCommand): boolean {
  if (command.type === 'START') {
    return state.status === 'IDLE'
  }
  if (
    state.status === 'IDLE'
    || !state.active
    || (command.sessionId !== undefined && command.sessionId !== state.active.id)
  ) {
    return false
  }
  switch (command.type) {
    case 'PAUSE':
      return state.status === 'RUNNING'
    case 'RESUME':
      return state.status === 'PAUSED'
    case 'EXCLUDE':
      return state.phase === 'FOCUS' && command.sessionId === state.active.id
    case 'SWITCH_TASK':
      return state.phase === 'FOCUS'
    default:
      return true
  }
}

function subtractSegments(
  segments: readonly SegmentResponse[],
  fromMs: number,
  toMs: number,
): { segments: SegmentResponse[]; removedMs: number } {
  const kept: SegmentResponse[] = []
  let removedMs = 0
  for (const segment of segments) {
    const startMs = parseInstant(segment.startedAt)
    const endMs = parseInstant(segment.endedAt)
    if (!(startMs < endMs)) continue
    if (endMs <= fromMs || startMs >= toMs) {
      kept.push(segment)
      continue
    }
    const overlapStart = Math.max(startMs, fromMs)
    const overlapEnd = Math.min(endMs, toMs)
    removedMs += overlapEnd - overlapStart
    if (startMs < fromMs) {
      kept.push({ taskId: segment.taskId, startedAt: segment.startedAt, endedAt: formatInstant(fromMs) })
    }
    if (toMs < endMs) {
      kept.push({ taskId: segment.taskId, startedAt: formatInstant(toMs), endedAt: segment.endedAt })
    }
  }
  return { segments: kept, removedMs }
}

function exclude(
  state: TimerMachineState,
  command: TimerCommand,
  nowMs: number,
): MachineResult {
  const { active, endsAtMs, pausedRemainingMs } = state
  if (!active) return { state, decision: 'CONFLICT', storedSession: null }
  const from = command.from
  const to = command.to
  const fromMs = from ? parseInstant(from) : Number.NaN
  const toMs = to ? parseInstant(to) : Number.NaN
  const invalid: MachineResult = { state, decision: 'INVALID_EXCLUDE', storedSession: null }
  const limit: MachineResult = { state, decision: 'SEGMENT_LIMIT', storedSession: null }

  if (!from || !to || !(fromMs < toMs && toMs <= nowMs)) return invalid

  const closedResult = subtractSegments(active.closedSegments, fromMs, toMs)
  const nextClosed = [...closedResult.segments]
  let removedMs = closedResult.removedMs

  if (state.status === 'RUNNING') {
    if (endsAtMs === null) return { state, decision: 'CONFLICT', storedSession: null }
    let nextSegmentStartMs = active.segmentStartedAtMs
    if (
      active.segmentStartedAtMs !== null
      && active.segmentStartedAtMs < nowMs
      && toMs > active.segmentStartedAtMs
    ) {
      const overlapStart = Math.max(active.segmentStartedAtMs, fromMs)
      removedMs += toMs - overlapStart
      if (active.segmentStartedAtMs < fromMs) {
        nextClosed.push({
          taskId: active.taskId,
          startedAt: formatInstant(active.segmentStartedAtMs),
          endedAt: formatInstant(fromMs),
        })
      }
      nextSegmentStartMs = toMs
    }
    if (removedMs <= 0) return invalid
    if (nextClosed.length + 1 > MAX_SEGMENTS) return limit
    return {
      state: transition(
        state,
        'RUNNING',
        'FOCUS',
        state.mode,
        { ...active, segmentStartedAtMs: nextSegmentStartMs, closedSegments: nextClosed },
        endsAtMs + removedMs,
        null,
        nowMs,
      ),
      decision: 'APPLIED',
      storedSession: null,
    }
  }

  if (pausedRemainingMs === null) return { state, decision: 'CONFLICT', storedSession: null }
  if (removedMs <= 0) return invalid
  if (nextClosed.length + 1 > MAX_SEGMENTS) return limit
  return {
    state: transition(
      state,
      'PAUSED',
      'FOCUS',
      state.mode,
      { ...active, segmentStartedAtMs: null, closedSegments: nextClosed },
      null,
      pausedRemainingMs + removedMs,
      nowMs,
    ),
    decision: 'APPLIED',
    storedSession: null,
  }
}

export function applyTimerCommandLocal(
  state: TimerMachineState,
  command: TimerCommand,
  nowMs: number,
  longBreakEvery: number,
): MachineResult {
  if (command.expectedVersion !== state.version || !canApply(state, command)) {
    return { state, decision: 'CONFLICT', storedSession: null }
  }
  const seenState = seenAt(state, nowMs)

  switch (command.type) {
    case 'START': {
      const phase: TimerPhase = command.phase ?? 'FOCUS'
      const mode: TimerMode = command.mode ?? 'TIMED'
      let durationSeconds: number
      if (mode === 'FLOW') {
        if (phase !== 'FOCUS') {
          return { state, decision: 'BUSINESS_RULE_VIOLATION', storedSession: null }
        }
        if (command.durationSeconds !== undefined && command.durationSeconds !== null) {
          return { state, decision: 'FLOW_DURATION', storedSession: null }
        }
        durationSeconds = FLOW_CAP_SECONDS
      } else {
        if (command.durationSeconds === undefined || command.durationSeconds === null) {
          return { state, decision: 'DURATION_REQUIRED', storedSession: null }
        }
        durationSeconds = command.durationSeconds
      }
      const active: ActiveSession = {
        id: command.sessionId ?? '',
        startedAtMs: nowMs,
        taskId: command.taskId ?? null,
        segmentStartedAtMs: phase === 'FOCUS' ? nowMs : null,
        closedSegments: [],
        intent: command.intent ?? null,
        longBreakEvery,
      }
      const restartsCycle = phase === 'FOCUS'
        && seenState.lastFocusedAtMs !== null
        && nowMs - seenState.lastFocusedAtMs >= CYCLE_IDLE_LIMIT_MS
      const next = seenAt(
        transition(
          restartsCycle ? { ...seenState, cycleIndex: 0 } : seenState,
          'RUNNING',
          phase,
          mode,
          active,
          nowMs + durationSeconds * 1000,
          null,
          nowMs,
        ),
        nowMs,
      )
      return { state: next, decision: 'APPLIED', storedSession: null }
    }

    case 'PAUSE': {
      if (!seenState.active || seenState.endsAtMs === null) {
        return { state, decision: 'CONFLICT', storedSession: null }
      }
      const active = switchSegment(seenState.active, seenState.active.taskId, nowMs, null)
      if (!active) {
        return { state, decision: 'SEGMENT_LIMIT', storedSession: null }
      }
      const remainingMs = seenState.endsAtMs - nowMs
      return {
        state: transition(
          seenState,
          'PAUSED',
          seenState.phase,
          seenState.mode,
          active,
          null,
          remainingMs,
          seenState.lastCommandAtMs,
        ),
        decision: 'APPLIED',
        storedSession: null,
      }
    }

    case 'RESUME': {
      if (!seenState.active || seenState.pausedRemainingMs === null) {
        return { state, decision: 'CONFLICT', storedSession: null }
      }
      const active = switchSegment(
        seenState.active,
        seenState.active.taskId,
        nowMs,
        seenState.phase === 'FOCUS' ? nowMs : null,
      )
      if (!active) {
        return { state, decision: 'SEGMENT_LIMIT', storedSession: null }
      }
      const resumedAtMs = active.segmentStartedAtMs ?? nowMs
      const next = seenAt(
        transition(
          seenState,
          'RUNNING',
          seenState.phase,
          seenState.mode,
          active,
          resumedAtMs + seenState.pausedRemainingMs,
          null,
          nowMs,
        ),
        nowMs,
      )
      return { state: next, decision: 'APPLIED', storedSession: null }
    }

    case 'EXTEND': {
      if (seenState.mode === 'FLOW') {
        return { state, decision: 'FLOW_EXTEND', storedSession: null }
      }
      const extendSeconds = command.extendSeconds ?? 300
      if (seenState.status === 'PAUSED' && seenState.pausedRemainingMs !== null) {
        return {
          state: transition(
            seenState,
            'PAUSED',
            seenState.phase,
            seenState.mode,
            seenState.active,
            null,
            seenState.pausedRemainingMs + extendSeconds * 1000,
            seenState.lastCommandAtMs,
          ),
          decision: 'APPLIED',
          storedSession: null,
        }
      }
      if (seenState.endsAtMs === null) {
        return { state, decision: 'CONFLICT', storedSession: null }
      }
      return {
        state: transition(
          seenState,
          'RUNNING',
          seenState.phase,
          seenState.mode,
          seenState.active,
          seenState.endsAtMs + extendSeconds * 1000,
          null,
          seenState.lastCommandAtMs,
        ),
        decision: 'APPLIED',
        storedSession: null,
      }
    }

    case 'EXCLUDE':
      return exclude(seenState, command, nowMs)

    case 'FINISH':
      return finish(
        seenState,
        nowMs,
        seenState.mode === 'FLOW' ? 'COMPLETED' : 'INTERRUPTED',
        null,
      )

    case 'DISCARD':
      return discard(seenState)

    case 'SWITCH_TASK': {
      if (!seenState.active) {
        return { state, decision: 'CONFLICT', storedSession: null }
      }
      const active = switchSegment(
        seenState.active,
        command.taskId ?? null,
        nowMs,
        seenState.status === 'RUNNING' ? nowMs : null,
      )
      if (!active) {
        return { state, decision: 'SEGMENT_LIMIT', storedSession: null }
      }
      return {
        state: transition(
          seenState,
          seenState.status,
          seenState.phase,
          seenState.mode,
          active,
          seenState.endsAtMs,
          seenState.pausedRemainingMs,
          nowMs,
        ),
        decision: 'APPLIED',
        storedSession: null,
      }
    }
  }
}

export function snapshotAt(state: TimerMachineState, nowMs: number): TimerSnapshot {
  const segmentEndMs = state.endsAtMs !== null && state.endsAtMs < nowMs ? state.endsAtMs : nowMs
  const focusedSeconds = state.active === null
    ? 0
    : Math.floor(totalSegmentsDurationMs(segmentsAt(state.active, segmentEndMs)) / 1000)

  const pausedRemainingSeconds = state.pausedRemainingMs === null
    ? null
    : Math.ceil(state.pausedRemainingMs / 1000)

  return {
    version: state.version,
    status: state.status,
    phase: state.phase,
    mode: state.mode,
    sessionId: state.active ? state.active.id : null,
    taskId: state.active ? state.active.taskId : null,
    startedAt: state.active ? formatInstant(state.active.startedAtMs) : null,
    endsAt: state.endsAtMs !== null ? formatInstant(state.endsAtMs) : null,
    pausedRemainingSeconds,
    pausedRemainingMillis: state.pausedRemainingMs,
    focusedSeconds,
    cycleIndex: state.cycleIndex,
    suggestedNextPhase: state.suggestedNextPhase,
    suggestedBreakSeconds: state.suggestedBreakSeconds,
    lastCompletedSessionId: state.lastCompletedSessionId,
    lastFocusedAt: state.lastFocusedAtMs !== null ? formatInstant(state.lastFocusedAtMs) : null,
    serverTime: formatInstant(nowMs),
    segments: state.active ? [...state.active.closedSegments] : [],
    segmentStartedAt:
      state.active && state.active.segmentStartedAtMs !== null
        ? formatInstant(state.active.segmentStartedAtMs)
        : null,
    intent: state.active ? state.active.intent : null,
    longBreakEvery: state.active ? state.active.longBreakEvery : null,
  }
}

export function liveStateFromState(state: TimerMachineState): LiveState {
  const pausedRemainingSeconds = state.pausedRemainingMs === null
    ? null
    : Math.ceil(state.pausedRemainingMs / 1000)

  return {
    status: state.status,
    phase: state.phase,
    mode: state.mode,
    sessionId: state.active ? state.active.id : null,
    taskId: state.active ? state.active.taskId : null,
    startedAt: state.active ? formatInstant(state.active.startedAtMs) : null,
    endsAt: state.endsAtMs !== null ? formatInstant(state.endsAtMs) : null,
    pausedRemainingSeconds,
    pausedRemainingMillis: state.pausedRemainingMs,
    segments: state.active ? [...state.active.closedSegments] : [],
    segmentStartedAt:
      state.active && state.active.segmentStartedAtMs !== null
        ? formatInstant(state.active.segmentStartedAtMs)
        : null,
    intent: state.active ? state.active.intent : null,
    longBreakEvery: state.active ? state.active.longBreakEvery : null,
    cycleIndex: state.cycleIndex,
    suggestedNextPhase: state.suggestedNextPhase,
    suggestedBreakSeconds: state.suggestedBreakSeconds,
  }
}
