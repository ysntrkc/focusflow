import { ApiError, isNetworkFailure } from '../api/client'
import {
  syncOfflineTimer,
  type OfflineSession,
  type OfflineSyncRequest,
  type OfflineSyncResponse,
  type SegmentResponse,
  type TimerCommand,
  type TimerSnapshot,
} from '../api/timer'
import { uuidv7 } from '../lib/uuidv7'
import { serverNow } from './clock'
import {
  applyTimerCommandLocal,
  expireTimer,
  formatInstant,
  liveStateFromState,
  MINIMUM_FOCUS_MS,
  parseInstant,
  snapshotAt,
  stateFromSnapshot,
  totalSegmentsDurationMs,
  type MachineDecision,
  type StoredSession,
  type TimerMachineState,
} from './machine'
import { t } from '../i18n'

export const OFFLINE_SYNC_SEPARATE_NOTICE = t('timer.offlineSeparate')
export const OFFLINE_SYNC_FAILED_TITLE = t('timer.offlineFailed')
export const OFFLINE_STORAGE_ERROR_NOTICE = t('timer.offlineStorage')

const OFFLINE_TIMER_KEY_PREFIX = 'focusflow.timerOffline'
const CACHED_SNAPSHOT_KEY_PREFIX = 'focusflow.timerSnapshot'
const OUTBOX_LOCK_PREFIX = 'ff-outbox:'
const OUTBOX_SYNC_LOCK_PREFIX = 'ff-outbox-sync:'

export class OfflineStorageError extends Error {
  constructor(message = 'Failed to persist offline timer state', cause?: unknown) {
    super(message, { cause })
    this.name = 'OfflineStorageError'
  }
}

export interface FrozenOfflineSync {
  payload: OfflineSyncRequest
  carriedCommandIds: string[]
  carriedSessionIds: string[]
  carriedStateVersion: number
}

export interface FailedOfflineSync {
  syncId: string
  failedAt: string
  detail: string | null
  payload: OfflineSyncRequest
}

export interface OfflineTimerOutbox {
  baseVersion: number
  state: TimerMachineState
  appliedCommandIds: string[]
  commands: TimerCommand[]
  sessions: OfflineSession[]
  pendingSync: FrozenOfflineSync | null
}

export interface OfflineTimerStore {
  outbox: OfflineTimerOutbox | null
  failed: FailedOfflineSync[]
}

export interface OfflineCommandResult {
  decision: MachineDecision
  snapshot: TimerSnapshot
  storedSession: StoredSession | null
}

export type OfflineFlushOutcome =
  | { status: 'IDLE' }
  | { status: 'SYNCED'; response: OfflineSyncResponse; hasMore: boolean }
  | { status: 'REJECTED'; failedSync: FailedOfflineSync; hasMore: boolean }
  | { status: 'RETRY_LATER'; error: unknown }

interface InFlightSync {
  controller: AbortController
  promise: Promise<OfflineFlushOutcome>
}

const listeners = new Set<() => void>()
const inFlightByUser = new Map<string, InFlightSync>()
const inTabLocks = new Map<string, Promise<unknown>>()
let sessionEpoch = 0

export function offlineTimerKey(userId: string): string {
  return `${OFFLINE_TIMER_KEY_PREFIX}:${userId}`
}

export function cachedTimerSnapshotKey(userId: string): string {
  return `${CACHED_SNAPSHOT_KEY_PREFIX}:${userId}`
}

function notify() {
  for (const listener of listeners) {
    listener()
  }
}

function handleCrossTabStorage(event: StorageEvent) {
  if (event.key === null || event.key.startsWith(`${OFFLINE_TIMER_KEY_PREFIX}:`)) {
    notify()
  }
}

export function subscribeOfflineTimer(listener: () => void) {
  if (listeners.size === 0 && typeof window !== 'undefined') {
    window.addEventListener('storage', handleCrossTabStorage)
  }
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
    if (listeners.size === 0 && typeof window !== 'undefined') {
      window.removeEventListener('storage', handleCrossTabStorage)
    }
  }
}

function withLock<T>(lockName: string, fn: () => Promise<T> | T): Promise<T> {
  const locks = typeof navigator !== 'undefined' ? navigator.locks : undefined
  if (locks && typeof locks.request === 'function') {
    return locks.request(lockName, async () => await fn())
  }
  const previous = inTabLocks.get(lockName) ?? Promise.resolve()
  const run = previous.then(() => fn(), () => fn())
  const tail = run.then(() => undefined, () => undefined)
  inTabLocks.set(lockName, tail)
  return run.finally(() => {
    if (inTabLocks.get(lockName) === tail) {
      inTabLocks.delete(lockName)
    }
  })
}

function withOutboxLock<T>(userId: string, fn: () => Promise<T> | T): Promise<T> {
  return withLock(`${OUTBOX_LOCK_PREFIX}${userId}`, fn)
}

function withOutboxSyncLock<T>(userId: string, fn: () => Promise<T> | T): Promise<T> {
  return withLock(`${OUTBOX_SYNC_LOCK_PREFIX}${userId}`, fn)
}

function emptyStore(): OfflineTimerStore {
  return { outbox: null, failed: [] }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function parseOfflineStore(raw: string | null): OfflineTimerStore {
  if (!raw) return emptyStore()
  try {
    const parsed: unknown = JSON.parse(raw)
    if (!isRecord(parsed)) return emptyStore()

    let outbox: OfflineTimerOutbox | null = null
    if (isRecord(parsed.outbox)) {
      const candidate = parsed.outbox
      if (
        typeof candidate.baseVersion === 'number'
        && isRecord(candidate.state)
        && Array.isArray(candidate.appliedCommandIds)
        && Array.isArray(candidate.sessions)
      ) {
        const rawState = candidate.state as unknown as Partial<TimerMachineState>
        const normalizedState: TimerMachineState = {
          ...(rawState as TimerMachineState),
          mode: rawState.mode ?? 'TIMED',
          suggestedBreakSeconds: rawState.suggestedBreakSeconds ?? null,
          lastFocusedAtMs: rawState.lastFocusedAtMs ?? null,
          lastCommandAtMs: rawState.lastCommandAtMs ?? null,
        }
        outbox = {
          baseVersion: candidate.baseVersion,
          state: normalizedState,
          appliedCommandIds: candidate.appliedCommandIds.filter((id): id is string => typeof id === 'string'),
          commands: Array.isArray(candidate.commands) ? candidate.commands as TimerCommand[] : [],
          sessions: candidate.sessions as OfflineSession[],
          pendingSync: isRecord(candidate.pendingSync)
            ? candidate.pendingSync as unknown as FrozenOfflineSync
            : null,
        }
      }
    }

    const failed = Array.isArray(parsed.failed)
      ? parsed.failed.filter((item): item is FailedOfflineSync =>
        isRecord(item)
        && typeof item.syncId === 'string'
        && typeof item.failedAt === 'string'
        && isRecord(item.payload),
      )
      : []

    return { outbox, failed }
  } catch {
    return emptyStore()
  }
}

export function readOfflineTimerStore(userId: string): OfflineTimerStore {
  if (!userId) return emptyStore()
  try {
    return parseOfflineStore(window.localStorage.getItem(offlineTimerKey(userId)))
  } catch {
    return emptyStore()
  }
}

function writeOfflineTimerStore(userId: string, store: OfflineTimerStore): void {
  const key = offlineTimerKey(userId)
  try {
    if (store.outbox === null && store.failed.length === 0) {
      window.localStorage.removeItem(key)
    } else {
      window.localStorage.setItem(key, JSON.stringify(store))
    }
  } catch (error) {
    throw new OfflineStorageError('Failed to persist offline timer state', error)
  }
  notify()
}

export function writeCachedTimerSnapshot(userId: string, snapshot: TimerSnapshot): void {
  if (!userId) return
  try {
    window.localStorage.setItem(cachedTimerSnapshotKey(userId), JSON.stringify(snapshot))
  } catch {
    // Ignore storage errors.
  }
}

export function readCachedTimerSnapshot(userId: string): TimerSnapshot | null {
  if (!userId) return null
  try {
    const raw = window.localStorage.getItem(cachedTimerSnapshotKey(userId))
    if (!raw) return null
    const parsed: unknown = JSON.parse(raw)
    if (
      isRecord(parsed)
      && typeof parsed.version === 'number'
      && typeof parsed.status === 'string'
      && typeof parsed.phase === 'string'
      && typeof parsed.serverTime === 'string'
    ) {
      return parsed as unknown as TimerSnapshot
    }
    return null
  } catch {
    return null
  }
}

export function hasOfflineTimerOutbox(userId: string): boolean {
  return readOfflineTimerStore(userId).outbox !== null
}

export function dismissFailedOfflineSync(userId: string, syncId: string): Promise<void> {
  if (!userId) return Promise.resolve()
  return withOutboxLock(userId, () => {
    const store = readOfflineTimerStore(userId)
    const nextFailed = store.failed.filter((entry) => entry.syncId !== syncId)
    if (nextFailed.length !== store.failed.length) {
      writeOfflineTimerStore(userId, { ...store, failed: nextFailed })
    }
  })
}

function toOfflineSession(stored: StoredSession): OfflineSession {
  return {
    id: stored.id,
    startedAt: stored.startedAt,
    endedAt: stored.endedAt,
    // The server accepts an offline AUTO_COMPLETED only for a flow that reached its cap (§3.12);
    // a timed session that ran out on the device uploads as COMPLETED, as before 5c.
    ...(stored.outcome === 'AUTO_COMPLETED' && stored.mode === 'FLOW'
      ? { outcome: 'AUTO_COMPLETED' as const, attendedUntil: stored.attendedUntil }
      : {
          outcome: stored.outcome === 'INTERRUPTED' ? 'INTERRUPTED' as const : 'COMPLETED' as const,
          attendedUntil: null,
        }),
    mode: stored.mode,
    intent: stored.intent,
    segments: stored.segments,
  }
}

function latestTimestampInOutbox(outbox: OfflineTimerOutbox): number {
  let latest = 0
  for (const session of outbox.sessions) {
    const endedMs = parseInstant(session.endedAt)
    if (!Number.isNaN(endedMs) && endedMs > latest) latest = endedMs
  }
  const active = outbox.state.active
  if (active) {
    if (active.startedAtMs > latest) latest = active.startedAtMs
    if (active.segmentStartedAtMs !== null && active.segmentStartedAtMs > latest) {
      latest = active.segmentStartedAtMs
    }
    for (const seg of active.closedSegments) {
      const endedMs = parseInstant(seg.endedAt)
      if (!Number.isNaN(endedMs) && endedMs > latest) latest = endedMs
    }
  }
  return latest
}

export function applyOfflineCommand(
  userId: string,
  baseSnapshot: TimerSnapshot,
  command: TimerCommand,
  nowMs: number,
  longBreakEvery: number,
): Promise<OfflineCommandResult> {
  if (command.type === 'EXCLUDE') {
    return Promise.reject(new Error('EXCLUDE is online-only and cannot be queued offline'))
  }
  return withOutboxLock(userId, () => {
    const store = readOfflineTimerStore(userId)
    const hadOutbox = store.outbox !== null

    const outbox: OfflineTimerOutbox = store.outbox
      ? {
          ...store.outbox,
          appliedCommandIds: [...store.outbox.appliedCommandIds],
          commands: [...store.outbox.commands],
          sessions: [...store.outbox.sessions],
        }
      : {
          baseVersion: baseSnapshot.version,
          state: stateFromSnapshot(baseSnapshot, nowMs),
          appliedCommandIds: [],
          commands: [],
          sessions: [],
          pendingSync: null,
        }

    const expiry = expireTimer(outbox.state, nowMs)
    outbox.state = expiry.state
    if (expiry.storedSession) {
      outbox.sessions.push(toOfflineSession(expiry.storedSession))
    }

    const localCommand: TimerCommand = {
      ...command,
      expectedVersion: outbox.state.version,
    }
    const result = applyTimerCommandLocal(outbox.state, localCommand, nowMs, longBreakEvery)

    if (result.decision === 'APPLIED') {
      outbox.state = result.state
      if (!outbox.appliedCommandIds.includes(command.commandId)) {
        outbox.appliedCommandIds.push(command.commandId)
      }
      outbox.commands.push(localCommand)
      if (result.storedSession) {
        outbox.sessions.push(toOfflineSession(result.storedSession))
      }
      writeOfflineTimerStore(userId, { ...store, outbox })
      return {
        decision: 'APPLIED',
        snapshot: snapshotAt(outbox.state, nowMs),
        storedSession: result.storedSession,
      }
    }

    if (hadOutbox && expiry.decision === 'APPLIED') {
      writeOfflineTimerStore(userId, { ...store, outbox })
    }

    return {
      decision: result.decision,
      snapshot: snapshotAt(outbox.state, nowMs),
      storedSession: expiry.storedSession,
    }
  })
}

export function expireOfflineTimer(
  userId: string,
  nowMs: number,
  baseSnapshot?: TimerSnapshot | null,
): Promise<{ snapshot: TimerSnapshot; storedSession: StoredSession | null } | null> {
  return withOutboxLock(userId, () => {
    const store = readOfflineTimerStore(userId)
    const outbox: OfflineTimerOutbox | null = store.outbox
      ? store.outbox
      : baseSnapshot
        ? {
            baseVersion: baseSnapshot.version,
            state: stateFromSnapshot(baseSnapshot, nowMs),
            appliedCommandIds: [],
            commands: [],
            sessions: [],
            pendingSync: null,
          }
        : null

    if (!outbox) return null

    const expiry = expireTimer(outbox.state, nowMs)
    if (expiry.decision !== 'APPLIED') return null

    const nextSessions = expiry.storedSession
      ? [...outbox.sessions, toOfflineSession(expiry.storedSession)]
      : outbox.sessions

    const nextOutbox: OfflineTimerOutbox = {
      ...outbox,
      state: expiry.state,
      sessions: nextSessions,
    }
    writeOfflineTimerStore(userId, { ...store, outbox: nextOutbox })
    return {
      snapshot: snapshotAt(nextOutbox.state, nowMs),
      storedSession: expiry.storedSession,
    }
  })
}

export function cancelOfflineTimerSyncs(): void {
  sessionEpoch += 1
  for (const entry of inFlightByUser.values()) {
    entry.controller.abort()
  }
  inFlightByUser.clear()
}

function clipSegmentsAfter(
  segments: readonly SegmentResponse[],
  cutoffMs: number,
): SegmentResponse[] {
  const clipped: SegmentResponse[] = []
  for (const segment of segments) {
    const startMs = parseInstant(segment.startedAt)
    const endMs = parseInstant(segment.endedAt)
    if (Number.isNaN(startMs) || Number.isNaN(endMs) || endMs <= cutoffMs) {
      continue
    }
    const nextStartMs = Math.max(startMs, cutoffMs)
    if (endMs <= nextStartMs) continue
    clipped.push({
      taskId: segment.taskId,
      startedAt: formatInstant(nextStartMs),
      endedAt: formatInstant(endMs),
    })
  }
  return clipped
}

function clearCarriedEntries(
  latestOutbox: OfflineTimerOutbox,
  frozen: FrozenOfflineSync,
  nextBaseVersion: number | null,
  splitContinuationCutoffMs: number | null,
): OfflineTimerOutbox | null {
  const carriedCmdSet = new Set(frozen.carriedCommandIds)
  const carriedSessSet = new Set(frozen.carriedSessionIds)

  const remainingCommandIds = latestOutbox.appliedCommandIds.filter((id) => !carriedCmdSet.has(id))
  const remainingCommands = latestOutbox.commands.filter((cmd) => !carriedCmdSet.has(cmd.commandId))
  let remainingSessions = latestOutbox.sessions.filter((sess) => !carriedSessSet.has(sess.id))
  let nextState = latestOutbox.state

  const hasNewWork =
    remainingCommandIds.length > 0
    || remainingSessions.length > 0
    || latestOutbox.state.version > frozen.carriedStateVersion

  if (!hasNewWork) {
    return null
  }

  if (
    splitContinuationCutoffMs !== null
    && frozen.payload.live.status !== 'IDLE'
    && frozen.payload.live.phase === 'FOCUS'
    && frozen.payload.live.sessionId
  ) {
    const frozenSessionId = frozen.payload.live.sessionId

    remainingSessions = remainingSessions.flatMap((session): OfflineSession[] => {
      if (session.id !== frozenSessionId) return [session]
      const clipped = clipSegmentsAfter(session.segments, splitContinuationCutoffMs)
      if (clipped.length === 0 || totalSegmentsDurationMs(clipped) < MINIMUM_FOCUS_MS) {
        return []
      }
      const firstSegStartMs = parseInstant(clipped[0]!.startedAt)
      const lastSegEndMs = parseInstant(clipped[clipped.length - 1]!.endedAt)
      const endedMs = parseInstant(session.endedAt)
      const startedMs = Math.max(firstSegStartMs, splitContinuationCutoffMs)
      const normalizedEndedMs = !Number.isNaN(endedMs) && endedMs >= lastSegEndMs
        ? endedMs
        : lastSegEndMs
      return [{
        ...session,
        id: uuidv7(),
        startedAt: formatInstant(startedMs),
        endedAt: formatInstant(normalizedEndedMs),
        segments: clipped,
        // The attendance cutoff may predate the split; the API rejects one before startedAt.
        attendedUntil: session.attendedUntil
          ? formatInstant(Math.max(parseInstant(session.attendedUntil), startedMs))
          : session.attendedUntil,
      }]
    })

    if (nextState.active && nextState.active.id === frozenSessionId) {
      const active = nextState.active
      const clippedClosed = clipSegmentsAfter(active.closedSegments, splitContinuationCutoffMs)
      const nextSegmentStartMs = active.segmentStartedAtMs !== null
        ? Math.max(active.segmentStartedAtMs, splitContinuationCutoffMs)
        : null
      const hasRemainingOpenSegment =
        nextState.status === 'RUNNING'
        && nextSegmentStartMs !== null
        && (nextState.endsAtMs === null || nextSegmentStartMs < nextState.endsAtMs)

      if (clippedClosed.length === 0 && !hasRemainingOpenSegment) {
        nextState = {
          ...nextState,
          status: 'IDLE',
          active: null,
          endsAtMs: null,
          pausedRemainingMs: null,
          lastSeenAtMs: null,
        }
      } else {
        nextState = {
          ...nextState,
          active: {
            ...active,
            id: uuidv7(),
            startedAtMs: Math.max(active.startedAtMs, splitContinuationCutoffMs),
            segmentStartedAtMs: hasRemainingOpenSegment ? nextSegmentStartMs : null,
            closedSegments: clippedClosed,
          },
          lastSeenAtMs:
            nextState.lastSeenAtMs !== null
              ? Math.max(nextState.lastSeenAtMs, splitContinuationCutoffMs)
              : null,
          lastCommandAtMs:
            nextState.lastCommandAtMs !== null
              ? Math.max(nextState.lastCommandAtMs, splitContinuationCutoffMs)
              : null,
        }
      }
    }

    if (remainingSessions.length === 0 && nextState.status === 'IDLE') {
      return null
    }
  }

  return {
    baseVersion: nextBaseVersion ?? latestOutbox.baseVersion,
    state: nextState,
    appliedCommandIds: remainingCommandIds,
    commands: remainingCommands,
    sessions: remainingSessions,
    pendingSync: null,
  }
}

function resolveSplitCutoffMs(
  frozen: FrozenOfflineSync,
  response: OfflineSyncResponse,
): number | null {
  const frozenSessionId = frozen.payload.live.sessionId
  if (
    frozen.payload.live.status === 'IDLE'
    || frozen.payload.live.phase !== 'FOCUS'
    || !frozenSessionId
  ) {
    return null
  }

  const deviceNowMs = parseInstant(frozen.payload.deviceNow)
  if (Number.isNaN(deviceNowMs)) return null

  const endsAtMs = frozen.payload.live.endsAt ? parseInstant(frozen.payload.live.endsAt) : Number.NaN

  if (response.result === 'ADOPTED') {
    if (response.snapshot.sessionId === frozenSessionId) {
      return null
    }
    if (response.snapshot.lastCompletedSessionId === frozenSessionId && !Number.isNaN(endsAtMs)) {
      return endsAtMs
    }
    return !Number.isNaN(endsAtMs) && endsAtMs < deviceNowMs ? endsAtMs : deviceNowMs
  }

  return !Number.isNaN(endsAtMs) && endsAtMs < deviceNowMs ? endsAtMs : deviceNowMs
}

function isOfflineSyncRejected(error: unknown): error is ApiError {
  if (!(error instanceof ApiError) || error.status !== 422) return false
  return !error.problem.code || error.problem.code === 'OFFLINE_SYNC_REJECTED'
}

export function flushOfflineTimer(
  userId: string,
  nowMsProvider: () => number = serverNow,
): Promise<OfflineFlushOutcome> {
  if (!userId) {
    return Promise.resolve({ status: 'IDLE' })
  }

  const existing = inFlightByUser.get(userId)
  if (existing) return existing.promise

  const initialStore = readOfflineTimerStore(userId)
  if (!initialStore.outbox) {
    return Promise.resolve({ status: 'IDLE' })
  }

  const myEpoch = sessionEpoch
  const controller = new AbortController()

  const promise = withOutboxSyncLock(userId, async (): Promise<OfflineFlushOutcome> => {
    if (myEpoch !== sessionEpoch || controller.signal.aborted) {
      return { status: 'RETRY_LATER', error: new DOMException('Aborted', 'AbortError') }
    }

    let frozen: FrozenOfflineSync | null
    try {
      frozen = await withOutboxLock(userId, () => {
        const store = readOfflineTimerStore(userId)
        if (!store.outbox) return null
        if (store.outbox.pendingSync) return store.outbox.pendingSync

        const currentOutbox = store.outbox
        const rawNowMs = nowMsProvider()
        const deviceNowMs = Math.max(rawNowMs, latestTimestampInOutbox(currentOutbox))
        const expiry = expireTimer(currentOutbox.state, deviceNowMs)

        const updatedState = expiry.state
        const updatedSessions = expiry.storedSession
          ? [...currentOutbox.sessions, toOfflineSession(expiry.storedSession)]
          : [...currentOutbox.sessions]

        const payload: OfflineSyncRequest = {
          syncId: uuidv7(),
          baseVersion: currentOutbox.baseVersion,
          appliedCommandIds: [...currentOutbox.appliedCommandIds],
          deviceNow: formatInstant(deviceNowMs),
          sessions: updatedSessions,
          live: liveStateFromState(updatedState),
        }
        const nextFrozen: FrozenOfflineSync = {
          payload,
          carriedCommandIds: [...currentOutbox.appliedCommandIds],
          carriedSessionIds: updatedSessions.map((sess) => sess.id),
          carriedStateVersion: updatedState.version,
        }

        const nextOutbox: OfflineTimerOutbox = {
          ...currentOutbox,
          state: updatedState,
          sessions: updatedSessions,
          pendingSync: nextFrozen,
        }
        writeOfflineTimerStore(userId, { ...store, outbox: nextOutbox })
        return nextFrozen
      })
    } catch (error) {
      return { status: 'RETRY_LATER', error }
    }

    if (!frozen) {
      return { status: 'IDLE' }
    }

    if (myEpoch !== sessionEpoch || controller.signal.aborted) {
      return { status: 'RETRY_LATER', error: new DOMException('Aborted', 'AbortError') }
    }

    const activeFrozen = frozen

    try {
      const response = await syncOfflineTimer(activeFrozen.payload, controller.signal)
      if (myEpoch !== sessionEpoch || controller.signal.aborted) {
        return { status: 'RETRY_LATER', error: new DOMException('Aborted', 'AbortError') }
      }

      const commit = await withOutboxLock(userId, () => {
        const latest = readOfflineTimerStore(userId)
        if (
          !latest.outbox
          || latest.outbox.pendingSync?.payload.syncId !== activeFrozen.payload.syncId
        ) {
          return { stale: true as const, hasMore: false }
        }

        const nextBase = response.result === 'ADOPTED'
          ? response.snapshot.version
          : latest.outbox.baseVersion
        const splitCutoffMs = resolveSplitCutoffMs(activeFrozen, response)
        const nextOutbox = clearCarriedEntries(
          latest.outbox,
          activeFrozen,
          nextBase,
          splitCutoffMs,
        )
        writeOfflineTimerStore(userId, { ...latest, outbox: nextOutbox })
        return { stale: false as const, hasMore: nextOutbox !== null }
      })

      if (commit.stale) {
        return { status: 'IDLE' }
      }

      return {
        status: 'SYNCED',
        response,
        hasMore: commit.hasMore,
      }
    } catch (error) {
      if (myEpoch !== sessionEpoch || controller.signal.aborted) {
        return { status: 'RETRY_LATER', error }
      }

      if (isOfflineSyncRejected(error)) {
        const failedSync: FailedOfflineSync = {
          syncId: activeFrozen.payload.syncId,
          failedAt: formatInstant(Date.now()),
          detail: error.problem.detail ?? null,
          payload: activeFrozen.payload,
        }
        try {
          const commit = await withOutboxLock(userId, () => {
            const latest = readOfflineTimerStore(userId)
            if (
              !latest.outbox
              || latest.outbox.pendingSync?.payload.syncId !== activeFrozen.payload.syncId
            ) {
              return { stale: true as const, hasMore: false }
            }
            const alreadyRecorded = latest.failed.some((item) => item.syncId === failedSync.syncId)
            const nextFailed = alreadyRecorded ? latest.failed : [...latest.failed, failedSync]
            const nextOutbox = clearCarriedEntries(latest.outbox, activeFrozen, null, null)
            writeOfflineTimerStore(userId, { outbox: nextOutbox, failed: nextFailed })
            return { stale: false as const, hasMore: nextOutbox !== null }
          })

          if (commit.stale) {
            return { status: 'IDLE' }
          }

          return {
            status: 'REJECTED',
            failedSync,
            hasMore: commit.hasMore,
          }
        } catch (storageError) {
          return { status: 'RETRY_LATER', error: storageError }
        }
      }

      if (isNetworkFailure(error)) {
        return { status: 'RETRY_LATER', error }
      }

      return { status: 'RETRY_LATER', error }
    }
  }).finally(() => {
    const current = inFlightByUser.get(userId)
    if (current?.promise === promise) {
      inFlightByUser.delete(userId)
    }
  })

  inFlightByUser.set(userId, { controller, promise })
  return promise
}

export interface FailedSessionRange {
  id: string
  startedAt: string
  endedAt: string
}

export function extractFailedSessionRanges(payload: OfflineSyncRequest): FailedSessionRange[] {
  const ranges: FailedSessionRange[] = payload.sessions.map((session) => ({
    id: session.id,
    startedAt: session.startedAt,
    endedAt: session.endedAt,
  }))

  if (
    payload.live.status !== 'IDLE'
    && payload.live.phase === 'FOCUS'
    && payload.live.sessionId
    && payload.live.startedAt
  ) {
    ranges.push({
      id: payload.live.sessionId,
      startedAt: payload.live.startedAt,
      endedAt: payload.deviceNow,
    })
  }

  return ranges
}
