import { useQuery, useQueryClient } from '@tanstack/react-query'
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type MutableRefObject,
  type ReactNode,
} from 'react'
import {
  ApiError,
  getErrorMessage,
  isNetworkFailure,
  onApiSuccess,
} from '../api/client'
import { defaultUserSettings, type Task, type UserSettings } from '../api/phase1'
import { queryKeys } from '../api/queries'
import { listRuns } from '../api/runs'
import {
  getFinishedSinceParam,
  notifyRunFinishedIfUnseen,
  runToFinishedEvent,
} from '../runs/runNotifications'
import {
  applyTimerCommand,
  getConflictSnapshot,
  getTimer,
  recordPresence,
  type TimerCommand,
  type TimerMode,
  type TimerPhase,
  type TimerSnapshot,
} from '../api/timer'
import { useAuth } from '../auth/AuthProvider'
import { formatCountdown } from '../lib/date'
import { uuidv7 } from '../lib/uuidv7'
import {
  isNativeApp,
  isWindowFocused,
  onFlowNudge,
  onShortcut,
  onSystemWake,
  onTimerEnded,
  onTrayAction,
  onWindowFocus,
  setTrayState,
} from '../native'
import { useNotice } from '../shell/NoticeContext'
import {
  computeFlowElapsedMs,
  computeFlowElapsedSeconds,
  computeRemainingMs,
  computeRemainingSeconds,
  flowNudgeThreshold,
  isFlowFocus,
  markClockResyncPending,
  phaseLabel,
  recordServerTimeSample,
  resetClockOffset,
  serverNow,
} from './clock'
import { startTimerEventStream } from './events'
import { snapshotAt } from './machine'
import {
  buildTrayStatePayload,
  idleTrayState,
  isExpiredRunningSnapshot,
  mapShortcutToCommand,
  mapTrayActionToCommand,
  type NativeTimerCommand,
} from './nativeActions'
import {
  applyOfflineCommand,
  cancelOfflineTimerSyncs,
  dismissFailedOfflineSync,
  expireOfflineTimer,
  flushOfflineTimer,
  hasOfflineTimerOutbox,
  OFFLINE_STORAGE_ERROR_NOTICE,
  OFFLINE_SYNC_SEPARATE_NOTICE,
  OfflineStorageError,
  readCachedTimerSnapshot,
  readOfflineTimerStore,
  subscribeOfflineTimer,
  writeCachedTimerSnapshot,
  type FailedOfflineSync,
  type OfflineTimerStore,
} from './offline'
import { SessionCompleteSheet } from './SessionCompleteSheet'
import {
  playCompletionTone,
  playSoftNudgeChime,
  requestNotificationPermissionOnFocusStart,
  showFlowNudgeNotification,
  showFocusCompleteNotification,
} from './sound'

export const TIMER_CONFLICT_NOTICE = 'Zamanlayıcı başka bir cihazda değişti'
export const TIMER_NETWORK_ERROR_NOTICE = 'Bağlantı yok, tekrar dene'
export const TIMER_SEGMENT_LIMIT_NOTICE = 'Bir odak oturumunda en fazla 100 bölüm olabilir.'
export const TIMER_UPDATE_INSTALLING_NOTICE = 'Güncelleme yüklenirken zamanlayıcı başlatılamaz.'
export const PRESENCE_INTERVAL_MS = 45_000
const MAX_DISTRACTIONS = 99

export interface CompletedSessionPrompt {
  sessionId: string
  taskIdHint: string | null
  startedAtHint: string | null
  wasFiveMinuteStart: boolean
  distractionsHint: number
}

export interface TimerCommandInput {
  type: TimerCommand['type']
  phase?: TimerPhase
  mode?: TimerMode
  durationSeconds?: number
  taskId?: string | null
  extendSeconds?: number
  intent?: string | null
  sessionId?: string
  from?: string
  to?: string
  expectedVersion?: number
  expectedSessionId?: string | null
}

interface LastFocusSession {
  sessionId: string | null
  taskId: string | null
  startedAt: string | null
}

interface TimerContextValue {
  snapshot: TimerSnapshot | undefined
  isOffline: boolean
  canExclude: boolean
  isStartBlocked: boolean
  distractions: number
  failedSyncs: readonly FailedOfflineSync[]
  dismissFailedSync: (syncId: string) => void
  isLoading: boolean
  error: unknown
  refetch: () => Promise<unknown>
  completedPrompt: CompletedSessionPrompt | null
  dismissCompletedPrompt: () => void
}

interface TimerCommandsContextValue {
  isCommandPending: boolean
  sendCommand: (input: TimerCommandInput) => Promise<TimerSnapshot | null>
  excludeAway: (sessionId: string, from: string, to: string) => Promise<TimerSnapshot | null>
  setStartBlocked: (blocked: boolean) => void
  incrementDistractions: () => void
}

const TimerContext = createContext<TimerContextValue | null>(null)
const TimerCommandsContext = createContext<TimerCommandsContextValue | null>(null)
const TimerRemainingContext = createContext<number | null>(null)

function readVisibility(): boolean {
  if (typeof document === 'undefined') return true
  return document.visibilityState !== 'hidden'
}

function readOnline(): boolean {
  if (typeof navigator === 'undefined') return true
  return navigator.onLine !== false
}

function isSameActiveFocus(snapshot: TimerSnapshot, sessionId: string): boolean {
  return (
    (snapshot.status === 'RUNNING' || snapshot.status === 'PAUSED')
    && snapshot.phase === 'FOCUS'
    && snapshot.sessionId === sessionId
  )
}

function waitForOnline(signal: AbortSignal): Promise<boolean> {
  if (signal.aborted) return Promise.resolve(false)
  if (readOnline()) return Promise.resolve(true)
  return new Promise<boolean>((resolve) => {
    const cleanup = () => {
      window.removeEventListener('online', handleOnline)
      signal.removeEventListener('abort', handleAbort)
    }
    const handleOnline = () => {
      cleanup()
      resolve(true)
    }
    const handleAbort = () => {
      cleanup()
      resolve(false)
    }
    window.addEventListener('online', handleOnline, { once: true })
    signal.addEventListener('abort', handleAbort, { once: true })
  })
}

function findCachedTaskTitle(
  queryClient: ReturnType<typeof useQueryClient>,
  taskId: string | null,
): string | null {
  if (!taskId) return null
  const taskQueries = queryClient.getQueriesData<Task[]>({ queryKey: queryKeys.allTasks })
  for (const [, tasks] of taskQueries) {
    const match = tasks?.find((task) => task.id === taskId)
    if (match) return match.title
  }
  return null
}

function useActiveTaskTitle(
  queryClient: ReturnType<typeof useQueryClient>,
  taskId: string | null,
): string | null {
  const [title, setTitle] = useState<string | null>(() => findCachedTaskTitle(queryClient, taskId))

  useEffect(() => {
    setTitle(findCachedTaskTitle(queryClient, taskId))
    if (!taskId) return
    return queryClient.getQueryCache().subscribe(() => {
      const next = findCachedTaskTitle(queryClient, taskId)
      setTitle((prev) => (prev === next ? prev : next))
    })
  }, [queryClient, taskId])

  return title
}

function readCachedFocusMinutes(queryClient: ReturnType<typeof useQueryClient>): number {
  return queryClient.getQueryData<UserSettings>(queryKeys.settings)?.focusMinutes
    ?? defaultUserSettings.focusMinutes
}

function useCachedFocusMinutes(queryClient: ReturnType<typeof useQueryClient>): number {
  const [focusMinutes, setFocusMinutes] = useState<number>(() => readCachedFocusMinutes(queryClient))

  useEffect(() => {
    setFocusMinutes(readCachedFocusMinutes(queryClient))
    return queryClient.getQueryCache().subscribe(() => {
      const next = readCachedFocusMinutes(queryClient)
      setFocusMinutes((prev) => (prev === next ? prev : next))
    })
  }, [queryClient])

  return focusMinutes
}

function computeDisplaySeconds(snapshot: TimerSnapshot): number {
  return isFlowFocus(snapshot)
    ? computeFlowElapsedSeconds(snapshot)
    : computeRemainingSeconds(snapshot)
}

function TimerTickProvider({
  snapshot,
  isVisible,
  focusMinutes,
  onExpired,
  onFlowNudgeTriggered,
  syncClockRef,
  children,
}: {
  snapshot: TimerSnapshot | undefined
  isVisible: boolean
  focusMinutes: number
  onExpired: (snapshot: TimerSnapshot) => void
  onFlowNudgeTriggered: (sessionId: string, thresholdMinutes: number) => void
  syncClockRef: MutableRefObject<(() => void) | null>
  children: ReactNode
}) {
  const isRunning = snapshot?.status === 'RUNNING'
  const snapshotKey = snapshot
    ? `${snapshot.sessionId ?? ''}:${snapshot.version}:${snapshot.status}:${snapshot.mode}:${snapshot.endsAt ?? ''}:${snapshot.segmentStartedAt ?? ''}:${snapshot.pausedRemainingSeconds ?? ''}`
    : ''

  const [tickState, setTickState] = useState<{ key: string; seconds: number }>(() => ({
    key: snapshotKey,
    seconds: snapshot ? computeDisplaySeconds(snapshot) : 0,
  }))

  const displaySeconds = !snapshot
    ? 0
    : snapshot.status !== 'RUNNING'
      ? computeDisplaySeconds(snapshot)
      : tickState.key === snapshotKey
        ? tickState.seconds
        : computeDisplaySeconds(snapshot)

  const checkAndUpdate = useCallback(() => {
    if (!snapshot || snapshot.status !== 'RUNNING') return
    const remainingMs = computeRemainingMs(snapshot)
    const sec = isFlowFocus(snapshot)
      ? computeFlowElapsedSeconds(snapshot)
      : Math.ceil(remainingMs / 1000)
    if (snapshot.endsAt && remainingMs <= 0) {
      onExpired(snapshot)
    } else if (!isNativeApp() && isFlowFocus(snapshot) && snapshot.sessionId) {
      const threshold = flowNudgeThreshold(computeFlowElapsedMs(snapshot), focusMinutes)
      if (threshold !== null) {
        onFlowNudgeTriggered(snapshot.sessionId, threshold)
      }
    }
    setTickState((prev) =>
      prev.key === snapshotKey && prev.seconds === sec
        ? prev
        : { key: snapshotKey, seconds: sec },
    )
  }, [snapshot, snapshotKey, focusMinutes, onExpired, onFlowNudgeTriggered])

  useEffect(() => {
    syncClockRef.current = checkAndUpdate
    return () => {
      if (syncClockRef.current === checkAndUpdate) {
        syncClockRef.current = null
      }
    }
  }, [syncClockRef, checkAndUpdate])

  // Check immediately on snapshot/visibility changes and tick 4x/sec while RUNNING and visible.
  // setTickState bails out whenever the displayed second has not changed.
  useEffect(() => {
    if (!isRunning) return

    checkAndUpdate()
    if (!isVisible) return

    const intervalId = window.setInterval(checkAndUpdate, 250)
    return () => window.clearInterval(intervalId)
  }, [isRunning, isVisible, checkAndUpdate])

  // Update document.title while RUNNING.
  useEffect(() => {
    if (snapshot?.status === 'RUNNING') {
      document.title = isFlowFocus(snapshot)
        ? `↑ ${formatCountdown(displaySeconds)} · Akış`
        : `${formatCountdown(displaySeconds)} · ${phaseLabel(snapshot.phase)}`
    } else {
      document.title = 'FocusFlow'
    }
  }, [snapshot, displaySeconds])

  useEffect(() => {
    return () => {
      document.title = 'FocusFlow'
    }
  }, [])

  return (
    <TimerRemainingContext.Provider value={displaySeconds}>
      {children}
    </TimerRemainingContext.Provider>
  )
}

export function TimerProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient()
  const { user } = useAuth()
  const userId = user?.id ?? null
  const { showNotice } = useNotice()

  const [isVisible, setIsVisible] = useState(readVisibility)
  const [isOnline, setIsOnline] = useState(readOnline)
  const [isOfflineSyncPending, setIsOfflineSyncPending] = useState(false)
  const [isCommandPending, setIsCommandPending] = useState(false)
  const [isStartBlocked, setIsStartBlocked] = useState(false)
  const [completedPrompt, setCompletedPrompt] = useState<CompletedSessionPrompt | null>(null)
  const [offlineStore, setOfflineStore] = useState<OfflineTimerStore>(() =>
    userId ? readOfflineTimerStore(userId) : { outbox: null, failed: [] },
  )

  const mountedRef = useRef(true)
  const startBlockedRef = useRef(false)
  const setStartBlocked = useCallback((blocked: boolean) => {
    startBlockedRef.current = blocked
    setIsStartBlocked(blocked)
  }, [])
  const authSessionEpochRef = useRef(0)
  const activeUserIdRef = useRef<string | null>(userId)
  const commandControllerRef = useRef<AbortController | null>(null)
  const excludeControllersRef = useRef<Set<AbortController>>(new Set())
  const offlineSyncInFlightRef = useRef(0)
  const syncClockRef = useRef<(() => void) | null>(null)

  const baselineInitializedRef = useRef(false)
  const notifiedCompletedIdsRef = useRef<Set<string>>(new Set())
  const osNotifiedSessionIdsRef = useRef<Set<string>>(new Set())
  const nudgedKeysRef = useRef<Set<string>>(new Set())
  const distractionsBySessionRef = useRef<Map<string, number>>(new Map())
  const [distractionsState, setDistractionsState] = useState<{ sessionId: string; count: number } | null>(null)
  const promptedCompletedIdsRef = useRef<Set<string>>(new Set())
  const fiveMinuteSessionIdsRef = useRef<Set<string>>(new Set())
  const pendingPromptRef = useRef<CompletedSessionPrompt | null>(null)
  const lastFocusSessionRef = useRef<LastFocusSession>({
    sessionId: null,
    taskId: null,
    startedAt: null,
  })
  const expiredRefetchKeyRef = useRef<string | null>(null)
  const expiryInFlightRef = useRef<{
    key: string
    promise: Promise<TimerSnapshot | undefined>
  } | null>(null)
  const commandInFlightRef = useRef(false)
  const runOfflineSyncRef = useRef<() => void>(() => undefined)

  useEffect(() => {
    mountedRef.current = true
    return () => {
      mountedRef.current = false
      authSessionEpochRef.current += 1
      commandControllerRef.current?.abort()
      commandControllerRef.current = null
      for (const controller of excludeControllersRef.current) {
        controller.abort()
      }
      excludeControllersRef.current.clear()
      commandInFlightRef.current = false
      offlineSyncInFlightRef.current = 0
      cancelOfflineTimerSyncs()
    }
  }, [])

  // Track browser online status for online-only actions such as EXCLUDE.
  useEffect(() => {
    const handleOnline = () => setIsOnline(true)
    const handleOffline = () => setIsOnline(false)
    setIsOnline(readOnline())
    window.addEventListener('online', handleOnline)
    window.addEventListener('offline', handleOffline)
    return () => {
      window.removeEventListener('online', handleOnline)
      window.removeEventListener('offline', handleOffline)
    }
  }, [])

  // Subscribe to per-user offline timer store updates.
  useEffect(() => {
    if (!userId) {
      setOfflineStore({ outbox: null, failed: [] })
      return
    }
    setOfflineStore(readOfflineTimerStore(userId))
    return subscribeOfflineTimer(() => {
      if (mountedRef.current && activeUserIdRef.current === userId) {
        setOfflineStore(readOfflineTimerStore(userId))
      }
    })
  }, [userId])

  const recordFocusMetadata = useCallback((incoming: TimerSnapshot) => {
    if (incoming.status !== 'IDLE' && incoming.phase === 'FOCUS') {
      lastFocusSessionRef.current = {
        sessionId: incoming.sessionId,
        taskId: incoming.taskId,
        startedAt: incoming.startedAt,
      }
    }
  }, [])

  const notifyFocusCompleteIfUnfocused = useCallback(
    (sessionId: string | null, taskTitle: string | null) => {
      if (sessionId && osNotifiedSessionIdsRef.current.has(sessionId)) {
        return
      }
      if (isNativeApp()) {
        void isWindowFocused()
          .then((focused) => {
            if (focused) return
            if (sessionId) {
              if (osNotifiedSessionIdsRef.current.has(sessionId)) return
              osNotifiedSessionIdsRef.current.add(sessionId)
            }
            showFocusCompleteNotification(taskTitle)
          })
          .catch(() => undefined)
        return
      }
      if (!readVisibility()) {
        if (sessionId) {
          osNotifiedSessionIdsRef.current.add(sessionId)
        }
        showFocusCompleteNotification(taskTitle)
      }
    },
    [],
  )

  const triggerFocusCompleted = useCallback(
    (sessionId: string) => {
      if (!activeUserIdRef.current) return

      const lastFocus = lastFocusSessionRef.current
      const matchesLastFocus = lastFocus.sessionId === null || lastFocus.sessionId === sessionId
      const taskIdHint = matchesLastFocus ? lastFocus.taskId : null
      const startedAtHint = matchesLastFocus ? lastFocus.startedAt : null
      const wasFiveMinuteStart = fiveMinuteSessionIdsRef.current.has(sessionId)
      const distractionsHint = distractionsBySessionRef.current.get(sessionId) ?? 0

      if (!notifiedCompletedIdsRef.current.has(sessionId)) {
        notifiedCompletedIdsRef.current.add(sessionId)
        void queryClient.invalidateQueries({ queryKey: queryKeys.allSessions })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })

        playCompletionTone()

        const taskTitle = findCachedTaskTitle(queryClient, taskIdHint)
        notifyFocusCompleteIfUnfocused(sessionId, taskTitle)
      }

      if (!promptedCompletedIdsRef.current.has(sessionId)) {
        const prompt: CompletedSessionPrompt = {
          sessionId,
          taskIdHint,
          startedAtHint,
          wasFiveMinuteStart,
          distractionsHint,
        }
        if (readVisibility()) {
          promptedCompletedIdsRef.current.add(sessionId)
          pendingPromptRef.current = null
          setCompletedPrompt(prompt)
        } else if (pendingPromptRef.current?.sessionId !== sessionId) {
          pendingPromptRef.current = prompt
        }
      }
    },
    [queryClient, notifyFocusCompleteIfUnfocused],
  )

  const ingestSnapshot = useCallback(
    (incoming: TimerSnapshot, source: 'stream' | 'http', options?: { bypassOfflineCheck?: boolean }) => {
      const currentUserId = activeUserIdRef.current
      if (!currentUserId) return

      recordServerTimeSample(incoming.serverTime)

      if (!options?.bypassOfflineCheck && hasOfflineTimerOutbox(currentUserId)) {
        // Server is reachable while offline outbox exists: flush the outbox instead of overwriting local state.
        runOfflineSyncRef.current()
        return
      }

      const current = queryClient.getQueryData<TimerSnapshot>(queryKeys.timer)
      const shouldAccept = source === 'stream'
        ? !current || incoming.version > current.version
        : !current || incoming.version >= current.version

      if (!shouldAccept) {
        syncClockRef.current?.()
        return
      }

      recordFocusMetadata(incoming)
      writeCachedTimerSnapshot(currentUserId, incoming)

      queryClient.setQueryData<TimerSnapshot>(queryKeys.timer, incoming)
      syncClockRef.current?.()

      if (!baselineInitializedRef.current) {
        baselineInitializedRef.current = true
        if (incoming.lastCompletedSessionId) {
          notifiedCompletedIdsRef.current.add(incoming.lastCompletedSessionId)
          osNotifiedSessionIdsRef.current.add(incoming.lastCompletedSessionId)
          promptedCompletedIdsRef.current.add(incoming.lastCompletedSessionId)
        }
        return
      }

      if (
        incoming.lastCompletedSessionId
        && (
          !notifiedCompletedIdsRef.current.has(incoming.lastCompletedSessionId)
          || !promptedCompletedIdsRef.current.has(incoming.lastCompletedSessionId)
        )
      ) {
        triggerFocusCompleted(incoming.lastCompletedSessionId)
      }
    },
    [queryClient, recordFocusMetadata, triggerFocusCompleted],
  )

  const runOfflineSync = useCallback(() => {
    const syncUserId = activeUserIdRef.current
    if (!syncUserId || !hasOfflineTimerOutbox(syncUserId)) return

    const syncEpoch = authSessionEpochRef.current
    offlineSyncInFlightRef.current += 1
    setIsOfflineSyncPending(true)
    void flushOfflineTimer(syncUserId, serverNow)
      .then((outcome) => {
        if (
          !mountedRef.current
          || authSessionEpochRef.current !== syncEpoch
          || activeUserIdRef.current !== syncUserId
        ) {
          return
        }

        if (outcome.status === 'SYNCED') {
          if (outcome.response.result === 'STORED_SEPARATELY') {
            showNotice(OFFLINE_SYNC_SEPARATE_NOTICE)
          }
          void queryClient.invalidateQueries({ queryKey: queryKeys.allSessions })
          void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
          void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
          void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
          void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })

          if (outcome.hasMore) {
            runOfflineSyncRef.current()
          } else {
            // Accept the authoritative server snapshot after the outbox is cleared.
            ingestSnapshot(outcome.response.snapshot, 'http', { bypassOfflineCheck: true })
          }
        } else if (outcome.status === 'REJECTED') {
          if (outcome.hasMore) {
            runOfflineSyncRef.current()
          } else {
            void queryClient.refetchQueries({ queryKey: queryKeys.timer })
          }
        } else if (outcome.status === 'RETRY_LATER' && outcome.error instanceof OfflineStorageError) {
          showNotice(OFFLINE_STORAGE_ERROR_NOTICE)
        }
      })
      .finally(() => {
        if (mountedRef.current && authSessionEpochRef.current === syncEpoch) {
          offlineSyncInFlightRef.current = Math.max(0, offlineSyncInFlightRef.current - 1)
          setIsOfflineSyncPending(offlineSyncInFlightRef.current > 0)
        }
      })
  }, [queryClient, ingestSnapshot, showNotice])

  useEffect(() => {
    runOfflineSyncRef.current = runOfflineSync
  }, [runOfflineSync])

  const timerQuery = useQuery({
    queryKey: queryKeys.timer,
    queryFn: async ({ signal }) => {
      const queryUserId = userId
      const snapshot = await getTimer(signal)
      if (
        signal.aborted
        || !mountedRef.current
        || !queryUserId
        || activeUserIdRef.current !== queryUserId
      ) {
        throw new DOMException('Aborted', 'AbortError')
      }
      recordServerTimeSample(snapshot.serverTime)
      syncClockRef.current?.()
      const current = queryClient.getQueryData<TimerSnapshot>(queryKeys.timer)
      if (current && current.version > snapshot.version) {
        return current
      }
      writeCachedTimerSnapshot(queryUserId, snapshot)
      return snapshot
    },
    enabled: Boolean(userId),
    retry: false,
  })

  // Process snapshots fetched via timerQuery for baseline & completion detection.
  const fetchedSnapshot = timerQuery.data
  useEffect(() => {
    const currentUserId = activeUserIdRef.current
    if (!fetchedSnapshot || !currentUserId) return

    if (hasOfflineTimerOutbox(currentUserId)) {
      runOfflineSyncRef.current()
      return
    }

    recordFocusMetadata(fetchedSnapshot)

    if (!baselineInitializedRef.current) {
      baselineInitializedRef.current = true
      if (fetchedSnapshot.lastCompletedSessionId) {
        notifiedCompletedIdsRef.current.add(fetchedSnapshot.lastCompletedSessionId)
        osNotifiedSessionIdsRef.current.add(fetchedSnapshot.lastCompletedSessionId)
        promptedCompletedIdsRef.current.add(fetchedSnapshot.lastCompletedSessionId)
      }
      return
    }

    if (
      fetchedSnapshot.lastCompletedSessionId
      && (
        !notifiedCompletedIdsRef.current.has(fetchedSnapshot.lastCompletedSessionId)
        || !promptedCompletedIdsRef.current.has(fetchedSnapshot.lastCompletedSessionId)
      )
    ) {
      triggerFocusCompleted(fetchedSnapshot.lastCompletedSessionId)
    }
  }, [fetchedSnapshot, recordFocusMetadata, triggerFocusCompleted])

  // Single SSE event stream per signed-in tab; aborts in-flight commands & closes stream on sign-out or user switch.
  useEffect(() => {
    authSessionEpochRef.current += 1
    activeUserIdRef.current = userId
    commandControllerRef.current?.abort()
    commandControllerRef.current = null
    for (const controller of excludeControllersRef.current) {
      controller.abort()
    }
    excludeControllersRef.current.clear()
    commandInFlightRef.current = false
    offlineSyncInFlightRef.current = 0
    setIsOfflineSyncPending(false)
    setIsCommandPending(false)
    cancelOfflineTimerSyncs()

    baselineInitializedRef.current = false
    notifiedCompletedIdsRef.current.clear()
    osNotifiedSessionIdsRef.current.clear()
    nudgedKeysRef.current.clear()
    distractionsBySessionRef.current.clear()
    setDistractionsState(null)
    promptedCompletedIdsRef.current.clear()
    fiveMinuteSessionIdsRef.current.clear()
    pendingPromptRef.current = null
    lastFocusSessionRef.current = { sessionId: null, taskId: null, startedAt: null }
    expiredRefetchKeyRef.current = null
    expiryInFlightRef.current = null
    setCompletedPrompt(null)

    if (!userId) {
      resetClockOffset()
      return
    }

    const streamEpoch = authSessionEpochRef.current
    const stream = startTimerEventStream({
      onTimer: (snapshot) => {
        if (authSessionEpochRef.current !== streamEpoch) return
        ingestSnapshot(snapshot, 'stream')
      },
      onSessionCompleted: (sessionId) => {
        if (authSessionEpochRef.current !== streamEpoch) return
        if (hasOfflineTimerOutbox(userId)) {
          runOfflineSyncRef.current()
          return
        }
        baselineInitializedRef.current = true
        triggerFocusCompleted(sessionId)
      },
      onSessionChanged: () => {
        if (authSessionEpochRef.current !== streamEpoch) return
        void queryClient.invalidateQueries({ queryKey: queryKeys.allSessions })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
      },
      onRunFinished: (event) => {
        if (authSessionEpochRef.current !== streamEpoch) return
        notifyRunFinishedIfUnseen(event)
        void queryClient.invalidateQueries({ queryKey: queryKeys.allRuns })
      },
      onConnected: () => {
        if (authSessionEpochRef.current !== streamEpoch) return
        const finishedSince = getFinishedSinceParam()
        void listRuns({ finishedSince })
          .then((finishedRuns) => {
            if (authSessionEpochRef.current !== streamEpoch || finishedRuns.length === 0) return
            for (const run of finishedRuns) {
              const finishedEvent = runToFinishedEvent(run)
              if (finishedEvent) {
                notifyRunFinishedIfUnseen(finishedEvent, run.finishedAt)
              }
            }
            void queryClient.invalidateQueries({ queryKey: queryKeys.allRuns })
          })
          .catch(() => undefined)
      },
    })

    // Attempt initial sync if an offline outbox was persisted from an earlier session.
    if (hasOfflineTimerOutbox(userId)) {
      runOfflineSyncRef.current()
    }

    return () => {
      authSessionEpochRef.current += 1
      commandControllerRef.current?.abort()
      commandControllerRef.current = null
      for (const controller of excludeControllersRef.current) {
        controller.abort()
      }
      excludeControllersRef.current.clear()
      commandInFlightRef.current = false
      offlineSyncInFlightRef.current = 0
      cancelOfflineTimerSyncs()
      stream.stop()
    }
  }, [userId, queryClient, ingestSnapshot, triggerFocusCompleted])

  // Reconnect triggers for offline sync: online event & any successful API response.
  useEffect(() => {
    if (!userId) return

    function handleOnline() {
      runOfflineSyncRef.current()
    }

    const unsubscribeApi = onApiSuccess((path) => {
      if (path !== '/timer/offline-sync' && hasOfflineTimerOutbox(userId)) {
        runOfflineSyncRef.current()
      }
    })

    window.addEventListener('online', handleOnline)
    return () => {
      window.removeEventListener('online', handleOnline)
      unsubscribeApi()
    }
  }, [userId])

  // Visibility tracking, monotonic clock resync, deferred prompt delivery, offline sync, and safety-net refetch.
  useEffect(() => {
    function handleVisibilityChange() {
      const visible = readVisibility()
      setIsVisible(visible)
      if (visible) {
        markClockResyncPending()
        syncClockRef.current?.()

        const pendingPrompt = pendingPromptRef.current
        if (pendingPrompt) {
          pendingPromptRef.current = null
          if (!promptedCompletedIdsRef.current.has(pendingPrompt.sessionId)) {
            promptedCompletedIdsRef.current.add(pendingPrompt.sessionId)
            setCompletedPrompt(pendingPrompt)
          }
        }

        if (userId) {
          if (hasOfflineTimerOutbox(userId)) {
            runOfflineSyncRef.current()
          } else {
            void queryClient.refetchQueries({ queryKey: queryKeys.timer })
          }
        }
      }
    }

    document.addEventListener('visibilitychange', handleVisibilityChange)
    return () => document.removeEventListener('visibilitychange', handleVisibilityChange)
  }, [queryClient, userId])

  const offlineSnapshot = useMemo(
    () => (offlineStore.outbox ? snapshotAt(offlineStore.outbox.state, serverNow()) : null),
    [offlineStore.outbox],
  )

  const cachedOfflineFallback = useMemo(() => {
    if (offlineSnapshot || timerQuery.data || !userId) return null
    if (timerQuery.isError && isNetworkFailure(timerQuery.error)) {
      return readCachedTimerSnapshot(userId)
    }
    return null
  }, [offlineSnapshot, timerQuery.data, timerQuery.isError, timerQuery.error, userId])

  const effectiveSnapshot = offlineSnapshot ?? timerQuery.data ?? cachedOfflineFallback ?? undefined
  const isOffline = offlineStore.outbox !== null
  const canExclude =
    isOnline
    && offlineStore.outbox === null
    && offlineStore.failed.length === 0
    && !isOfflineSyncPending

  // Presence ping every 45 s while signed in, RUNNING, and online (any tab visibility).
  const isRunning = effectiveSnapshot?.status === 'RUNNING'
  useEffect(() => {
    if (!userId || !isRunning || isOffline) return

    const controller = new AbortController()
    const intervalId = window.setInterval(() => {
      if (typeof navigator !== 'undefined' && navigator.onLine === false) return
      if (hasOfflineTimerOutbox(userId)) return
      void recordPresence(controller.signal).catch(() => undefined)
    }, PRESENCE_INTERVAL_MS)

    return () => {
      window.clearInterval(intervalId)
      controller.abort()
    }
  }, [userId, isRunning, isOffline])

  const expireAndRefreshSnapshot = useCallback(
    (
      expiredSnapshot: TimerSnapshot,
      { deduplicate = false }: { deduplicate?: boolean } = {},
    ): Promise<TimerSnapshot | undefined> => {
      const currentUserId = activeUserIdRef.current
      if (!currentUserId) return Promise.resolve(undefined)

      const expiryKey = `${expiredSnapshot.sessionId ?? ''}:${expiredSnapshot.version}`
      if (expiryInFlightRef.current?.key === expiryKey) {
        return expiryInFlightRef.current.promise
      }
      if (deduplicate && expiredRefetchKeyRef.current === expiryKey) {
        return Promise.resolve(undefined)
      }
      expiredRefetchKeyRef.current = expiryKey
      const expiryEpoch = authSessionEpochRef.current

      const isStaleExpiry = () =>
        !mountedRef.current
        || authSessionEpochRef.current !== expiryEpoch
        || activeUserIdRef.current !== currentUserId

      const run = async (): Promise<TimerSnapshot | undefined> => {
        if (hasOfflineTimerOutbox(currentUserId)) {
          try {
            const expired = await expireOfflineTimer(currentUserId, serverNow())
            if (isStaleExpiry()) return undefined
            if (expired?.storedSession) {
              playCompletionTone()
              if (isNativeApp()) {
                const lastSegment = expired.storedSession.segments.at(-1)
                const taskTitle = findCachedTaskTitle(
                  queryClient,
                  lastSegment?.taskId ?? expiredSnapshot.taskId,
                )
                notifyFocusCompleteIfUnfocused(expired.storedSession.id, taskTitle)
              }
            }
            const refreshedStore = readOfflineTimerStore(currentUserId)
            return refreshedStore.outbox
              ? snapshotAt(refreshedStore.outbox.state, serverNow())
              : expired?.snapshot
          } catch (error: unknown) {
            if (isStaleExpiry()) return undefined
            if (error instanceof OfflineStorageError) {
              showNotice(OFFLINE_STORAGE_ERROR_NOTICE)
            }
            return undefined
          }
        }

        try {
          await queryClient.refetchQueries({ queryKey: queryKeys.timer }, { throwOnError: true })
          if (isStaleExpiry()) return undefined
          return queryClient.getQueryData<TimerSnapshot>(queryKeys.timer)
        } catch (error: unknown) {
          if (isStaleExpiry()) return undefined
          if (error instanceof DOMException && error.name === 'AbortError') return undefined
          if (!isNetworkFailure(error)) return undefined

          const cached = readCachedTimerSnapshot(currentUserId)
          const baseSnapshot =
            cached && cached.version >= expiredSnapshot.version ? cached : expiredSnapshot

          try {
            const expired = await expireOfflineTimer(currentUserId, serverNow(), baseSnapshot)
            if (isStaleExpiry()) return undefined
            if (expired?.storedSession) {
              playCompletionTone()
              if (isNativeApp()) {
                const lastSegment = expired.storedSession.segments.at(-1)
                const taskTitle = findCachedTaskTitle(
                  queryClient,
                  lastSegment?.taskId ?? expiredSnapshot.taskId,
                )
                notifyFocusCompleteIfUnfocused(expired.storedSession.id, taskTitle)
              }
            }
            const refreshedStore = readOfflineTimerStore(currentUserId)
            return refreshedStore.outbox
              ? snapshotAt(refreshedStore.outbox.state, serverNow())
              : expired?.snapshot
          } catch (storageError) {
            if (isStaleExpiry()) return undefined
            if (storageError instanceof OfflineStorageError) {
              showNotice(OFFLINE_STORAGE_ERROR_NOTICE)
            }
            return undefined
          }
        }
      }

      const promise = run().finally(() => {
        if (expiryInFlightRef.current?.promise === promise) {
          expiryInFlightRef.current = null
        }
      })
      expiryInFlightRef.current = { key: expiryKey, promise }
      return promise
    },
    [queryClient, showNotice, notifyFocusCompleteIfUnfocused],
  )

  const handleExpired = useCallback(
    (expiredSnapshot: TimerSnapshot) => {
      void expireAndRefreshSnapshot(expiredSnapshot, { deduplicate: true })
    },
    [expireAndRefreshSnapshot],
  )

  const excludeAway = useCallback(
    async (sessionId: string, from: string, to: string): Promise<TimerSnapshot | null> => {
      const commandUserId = activeUserIdRef.current
      if (!commandUserId) return null

      const canSendOnlineExclude = () => {
        const store = readOfflineTimerStore(commandUserId)
        return (
          readOnline()
          && store.outbox === null
          && store.failed.length === 0
          && offlineSyncInFlightRef.current === 0
        )
      }

      if (!canSendOnlineExclude()) return null

      const current = queryClient.getQueryData<TimerSnapshot>(queryKeys.timer)
      if (!current || !isSameActiveFocus(current, sessionId)) {
        return null
      }

      const commandId = uuidv7()
      const commandEpoch = authSessionEpochRef.current
      const controller = new AbortController()
      excludeControllersRef.current.add(controller)

      const isStale = () =>
        !mountedRef.current
        || authSessionEpochRef.current !== commandEpoch
        || activeUserIdRef.current !== commandUserId
        || controller.signal.aborted

      let expectedVersion = current.version
      let retriedNetwork = false
      let retriedConflict = false

      try {
        while (true) {
          const command: TimerCommand = {
            commandId,
            type: 'EXCLUDE',
            expectedVersion,
            sessionId,
            from,
            to,
          }

          try {
            const nextSnapshot = await applyTimerCommand(command, controller.signal)
            if (isStale()) return null
            ingestSnapshot(nextSnapshot, 'http')
            return nextSnapshot
          } catch (error) {
            if (isStale()) return null

            const conflictSnapshot = getConflictSnapshot(error)
            if (conflictSnapshot) {
              ingestSnapshot(conflictSnapshot, 'http')
              if (!retriedConflict && isSameActiveFocus(conflictSnapshot, sessionId)) {
                retriedConflict = true
                expectedVersion = conflictSnapshot.version
                continue
              }
              return null
            }

            if (isNetworkFailure(error) && !retriedNetwork) {
              retriedNetwork = true
              if (!readOnline()) {
                const backOnline = await waitForOnline(controller.signal)
                if (!backOnline || isStale()) return null
              }
              if (!canSendOnlineExclude()) return null
              continue
            }

            return null
          }
        }
      } finally {
        excludeControllersRef.current.delete(controller)
      }
    },
    [queryClient, ingestSnapshot],
  )

  const sendCommand = useCallback(
    async (input: TimerCommandInput): Promise<TimerSnapshot | null> => {
      if (input.type === 'EXCLUDE') {
        if (!input.sessionId || !input.from || !input.to) return null
        return excludeAway(input.sessionId, input.from, input.to)
      }
      if (input.type === 'START' && startBlockedRef.current) {
        showNotice(TIMER_UPDATE_INSTALLING_NOTICE)
        return null
      }
      if (commandInFlightRef.current) return null
      const commandUserId = activeUserIdRef.current
      if (!commandUserId) return null

      const currentStore = readOfflineTimerStore(commandUserId)
      const current = currentStore.outbox
        ? snapshotAt(currentStore.outbox.state, serverNow())
        : (queryClient.getQueryData<TimerSnapshot>(queryKeys.timer) ?? readCachedTimerSnapshot(commandUserId))
      if (!current) return null

      if (
        (input.expectedVersion !== undefined && current.version !== input.expectedVersion)
        || (input.expectedSessionId !== undefined && current.sessionId !== input.expectedSessionId)
      ) {
        showNotice(TIMER_CONFLICT_NOTICE)
        return null
      }

      if (input.type === 'START' && input.phase === 'FOCUS') {
        requestNotificationPermissionOnFocusStart()
      }

      const normalizedTaskId = input.taskId ? input.taskId : undefined
      const normalizedIntent = input.intent?.trim() ? input.intent.trim() : undefined
      const expectedVersion = input.expectedVersion ?? current.version
      const sessionId = input.type === 'START' ? uuidv7() : input.sessionId

      if (input.type === 'START' && input.phase === 'FOCUS' && input.durationSeconds === 300 && sessionId) {
        fiveMinuteSessionIdsRef.current.add(sessionId)
      }

      const command: TimerCommand = {
        commandId: uuidv7(),
        type: input.type,
        expectedVersion,
        ...(sessionId !== undefined ? { sessionId } : {}),
        ...(input.from !== undefined ? { from: input.from } : {}),
        ...(input.to !== undefined ? { to: input.to } : {}),
        ...(input.phase !== undefined ? { phase: input.phase } : {}),
        ...(input.mode !== undefined ? { mode: input.mode } : {}),
        ...(input.mode !== 'FLOW' && input.durationSeconds !== undefined
          ? { durationSeconds: input.durationSeconds }
          : {}),
        ...(normalizedTaskId !== undefined ? { taskId: normalizedTaskId } : {}),
        ...(input.extendSeconds !== undefined ? { extendSeconds: input.extendSeconds } : {}),
        ...(normalizedIntent !== undefined ? { intent: normalizedIntent } : {}),
      }

      const longBreakEvery = queryClient.getQueryData<UserSettings>(queryKeys.settings)?.longBreakEvery ?? 4
      const commandEpoch = authSessionEpochRef.current

      const isCommandSessionStale = () =>
        !mountedRef.current
        || authSessionEpochRef.current !== commandEpoch
        || activeUserIdRef.current !== commandUserId

      const applyLocally = async (): Promise<TimerSnapshot | null> => {
        try {
          const local = await applyOfflineCommand(commandUserId, current, command, serverNow(), longBreakEvery)
          if (isCommandSessionStale()) return null
          if (local.decision === 'SEGMENT_LIMIT') {
            showNotice(TIMER_SEGMENT_LIMIT_NOTICE)
            return null
          }
          if (local.decision === 'FLOW_EXTEND') {
            showNotice('Akış oturumu uzatılamaz.')
            return null
          }
          if (local.decision === 'CONFLICT') {
            showNotice(TIMER_CONFLICT_NOTICE)
            return null
          }
          if (local.decision !== 'APPLIED') {
            return null
          }
          recordFocusMetadata(local.snapshot)
          syncClockRef.current?.()
          return local.snapshot
        } catch (storageError) {
          if (isCommandSessionStale()) return null
          if (storageError instanceof OfflineStorageError) {
            showNotice(OFFLINE_STORAGE_ERROR_NOTICE)
            return null
          }
          throw storageError
        }
      }

      // When offline outbox is already active, apply subsequent commands locally until offline-sync reconciles.
      if (currentStore.outbox !== null) {
        commandInFlightRef.current = true
        try {
          return await applyLocally()
        } finally {
          commandInFlightRef.current = false
        }
      }

      const controller = new AbortController()
      commandControllerRef.current = controller
      commandInFlightRef.current = true
      setIsCommandPending(true)

      const isStaleSession = () =>
        isCommandSessionStale() || controller.signal.aborted

      try {
        const nextSnapshot = await applyTimerCommand(command, controller.signal)
        if (isStaleSession()) return null

        ingestSnapshot(nextSnapshot, 'http')
        return nextSnapshot
      } catch (error) {
        if (isStaleSession()) return null

        const conflictSnapshot = getConflictSnapshot(error)
        if (conflictSnapshot) {
          ingestSnapshot(conflictSnapshot, 'http')
          showNotice(TIMER_CONFLICT_NOTICE)
          return null
        }

        if (error instanceof ApiError) {
          showNotice(getErrorMessage(error, 'Zamanlayıcı güncellenemedi. Tekrar dene.'))
          return null
        }

        if (isNetworkFailure(error)) {
          return await applyLocally()
        }

        showNotice(TIMER_NETWORK_ERROR_NOTICE)
        return null
      } finally {
        if (commandControllerRef.current === controller) {
          commandControllerRef.current = null
          commandInFlightRef.current = false
          if (mountedRef.current) {
            setIsCommandPending(false)
          }
        }
      }
    },
    [queryClient, ingestSnapshot, recordFocusMetadata, showNotice, excludeAway],
  )

  const dismissCompletedPrompt = useCallback(() => {
    setCompletedPrompt(null)
  }, [])

  const activeTaskId = effectiveSnapshot && effectiveSnapshot.status !== 'IDLE'
    ? effectiveSnapshot.taskId
    : null
  const activeTaskTitle = useActiveTaskTitle(queryClient, activeTaskId)
  const focusMinutes = useCachedFocusMinutes(queryClient)

  const latestSnapshotRef = useRef<TimerSnapshot | undefined>(effectiveSnapshot)
  useEffect(() => {
    latestSnapshotRef.current = effectiveSnapshot
  }, [effectiveSnapshot])

  const handleWebFlowNudge = useCallback(
    (sessionId: string, thresholdMinutes: number) => {
      const key = `${sessionId}:${thresholdMinutes}`
      if (nudgedKeysRef.current.has(key)) return
      nudgedKeysRef.current.add(key)
      playSoftNudgeChime()
      showFlowNudgeNotification(thresholdMinutes)
      showNotice(`${thresholdMinutes} dk oldu — mola ister misin?`)
    },
    [showNotice],
  )

  const incrementDistractions = useCallback(() => {
    const snap = latestSnapshotRef.current
    if (!snap || snap.status === 'IDLE' || snap.phase !== 'FOCUS' || !snap.sessionId) return
    const sessionId = snap.sessionId
    const currentCount = distractionsBySessionRef.current.get(sessionId) ?? 0
    const nextCount = Math.min(MAX_DISTRACTIONS, currentCount + 1)
    distractionsBySessionRef.current.set(sessionId, nextCount)
    setDistractionsState({ sessionId, count: nextCount })
  }, [])

  const activeSessionId = effectiveSnapshot && effectiveSnapshot.status !== 'IDLE' && effectiveSnapshot.phase === 'FOCUS'
    ? effectiveSnapshot.sessionId
    : null
  const distractions = activeSessionId && distractionsState?.sessionId === activeSessionId
    ? distractionsState.count
    : activeSessionId
      ? (distractionsBySessionRef.current.get(activeSessionId) ?? 0)
      : 0

  // Push tray state to the native shell on every timer state, task title, or focusMinutes change.
  useEffect(() => {
    if (!isNativeApp()) return
    if (!userId) {
      void setTrayState(idleTrayState()).catch(() => undefined)
      return
    }
    if (!effectiveSnapshot) return
    void setTrayState(buildTrayStatePayload(effectiveSnapshot, activeTaskTitle, focusMinutes)).catch(() => undefined)
  }, [userId, effectiveSnapshot, activeTaskTitle, focusMinutes])

  useEffect(() => {
    if (!isNativeApp()) return
    return () => {
      void setTrayState(idleTrayState()).catch(() => undefined)
    }
  }, [])

  // Handle tray menu actions and global shortcuts by mapping them to existing timer commands.
  useEffect(() => {
    if (!userId || !isNativeApp()) return

    const readCurrentSnapshot = (): TimerSnapshot | undefined => {
      const store = readOfflineTimerStore(userId)
      if (store.outbox) {
        return snapshotAt(store.outbox.state, serverNow())
      }
      return (
        queryClient.getQueryData<TimerSnapshot>(queryKeys.timer)
        ?? latestSnapshotRef.current
      )
    }

    const resolveFreshSnapshot = async (): Promise<TimerSnapshot | undefined> => {
      const actionEpoch = authSessionEpochRef.current
      let snapshot = readCurrentSnapshot()
      if (!snapshot) return undefined

      if (isExpiredRunningSnapshot(snapshot)) {
        const refreshed = await expireAndRefreshSnapshot(snapshot)
        if (
          !mountedRef.current
          || authSessionEpochRef.current !== actionEpoch
          || activeUserIdRef.current !== userId
        ) {
          return undefined
        }
        snapshot = refreshed ?? readCurrentSnapshot()
        if (!snapshot || isExpiredRunningSnapshot(snapshot)) {
          return undefined
        }
      }

      return snapshot
    }

    const dispatchNativeCommand = (command: NativeTimerCommand | null) => {
      if (!command) return
      void sendCommand(command)
    }

    const unsubscribeTray = onTrayAction((action) => {
      if (action === 'capture') return
      void resolveFreshSnapshot().then((snapshot) => {
        if (!snapshot) return
        const settings = queryClient.getQueryData<UserSettings>(queryKeys.settings)
        dispatchNativeCommand(mapTrayActionToCommand(action, snapshot, settings))
      })
    })

    const unsubscribeShortcut = onShortcut((action) => {
      if (action === 'capture') return
      void resolveFreshSnapshot().then((snapshot) => {
        if (!snapshot) return
        const settings = queryClient.getQueryData<UserSettings>(queryKeys.settings)
        dispatchNativeCommand(mapShortcutToCommand(action, snapshot, settings))
      })
    })

    return () => {
      unsubscribeTray()
      unsubscribeShortcut()
    }
  }, [userId, queryClient, sendCommand, expireAndRefreshSnapshot])

  // Native reconnect on window focus/show, system-wake, and tray-clock timer-ended signal.
  useEffect(() => {
    if (!isNativeApp()) return

    const handleReconnect = () => {
      markClockResyncPending()
      syncClockRef.current?.()

      if (readVisibility()) {
        const pendingPrompt = pendingPromptRef.current
        if (pendingPrompt) {
          pendingPromptRef.current = null
          if (!promptedCompletedIdsRef.current.has(pendingPrompt.sessionId)) {
            promptedCompletedIdsRef.current.add(pendingPrompt.sessionId)
            setCompletedPrompt(pendingPrompt)
          }
        }
      }

      if (userId) {
        if (hasOfflineTimerOutbox(userId)) {
          runOfflineSyncRef.current()
        } else {
          void queryClient.refetchQueries({ queryKey: queryKeys.timer })
        }
      }
    }

    const unsubscribeFocus = onWindowFocus(handleReconnect)
    const unsubscribeWake = onSystemWake(handleReconnect)

    const unsubscribeTimerEnded = onTimerEnded((event) => {
      if (event.notified && event.sessionId) {
        osNotifiedSessionIdsRef.current.add(event.sessionId)
      }
      markClockResyncPending()
      syncClockRef.current?.()

      if (userId) {
        if (hasOfflineTimerOutbox(userId)) {
          runOfflineSyncRef.current()
        } else {
          void queryClient.refetchQueries({ queryKey: queryKeys.timer })
        }
      }
    })

    const unsubscribeFlowNudge = onFlowNudge((event) => {
      const key = `${event.sessionId}:${event.thresholdMinutes}`
      if (nudgedKeysRef.current.has(key)) return
      nudgedKeysRef.current.add(key)
      playSoftNudgeChime()
      showNotice(`${event.thresholdMinutes} dk oldu — mola ister misin?`)
    })

    return () => {
      unsubscribeFocus()
      unsubscribeWake()
      unsubscribeTimerEnded()
      unsubscribeFlowNudge()
    }
  }, [queryClient, userId, showNotice])

  const dismissFailedSync = useCallback(
    (syncId: string) => {
      if (!userId) return
      void dismissFailedOfflineSync(userId, syncId).catch((error: unknown) => {
        if (mountedRef.current && error instanceof OfflineStorageError) {
          showNotice(OFFLINE_STORAGE_ERROR_NOTICE)
        }
      })
    },
    [userId, showNotice],
  )

  const {
    isPending: isTimerPending,
    error: timerError,
    refetch: refetchTimerQuery,
  } = timerQuery

  const refetch = useCallback(() => refetchTimerQuery(), [refetchTimerQuery])

  const effectiveError = effectiveSnapshot ? null : timerError

  const snapshotValue = useMemo<TimerContextValue>(
    () => ({
      snapshot: effectiveSnapshot,
      isOffline,
      canExclude,
      isStartBlocked,
      distractions,
      failedSyncs: offlineStore.failed,
      dismissFailedSync,
      isLoading: isTimerPending && !effectiveSnapshot,
      error: effectiveError,
      refetch,
      completedPrompt,
      dismissCompletedPrompt,
    }),
    [
      effectiveSnapshot,
      isOffline,
      canExclude,
      isStartBlocked,
      distractions,
      offlineStore.failed,
      dismissFailedSync,
      isTimerPending,
      effectiveError,
      refetch,
      completedPrompt,
      dismissCompletedPrompt,
    ],
  )

  const commandsValue = useMemo<TimerCommandsContextValue>(
    () => ({
      isCommandPending,
      sendCommand,
      excludeAway,
      setStartBlocked,
      incrementDistractions,
    }),
    [isCommandPending, sendCommand, excludeAway, setStartBlocked, incrementDistractions],
  )

  return (
    <TimerContext.Provider value={snapshotValue}>
      <TimerCommandsContext.Provider value={commandsValue}>
        <TimerTickProvider
          snapshot={effectiveSnapshot}
          isVisible={isVisible}
          focusMinutes={focusMinutes}
          onExpired={handleExpired}
          onFlowNudgeTriggered={handleWebFlowNudge}
          syncClockRef={syncClockRef}
        >
          {children}
          <SessionCompleteSheet prompt={completedPrompt} onClose={dismissCompletedPrompt} />
        </TimerTickProvider>
      </TimerCommandsContext.Provider>
    </TimerContext.Provider>
  )
}

export function useTimer() {
  const ctx = useContext(TimerContext)
  if (!ctx) throw new Error('useTimer, TimerProvider içinde kullanılmalıdır.')
  return ctx
}

export function useRemaining() {
  const remaining = useContext(TimerRemainingContext)
  if (remaining === null) throw new Error('useRemaining, TimerProvider içinde kullanılmalıdır.')
  return remaining
}

export function useTimerCommands() {
  const ctx = useContext(TimerCommandsContext)
  if (!ctx) throw new Error('useTimerCommands, TimerProvider içinde kullanılmalıdır.')
  const { sendCommand, excludeAway, setStartBlocked, incrementDistractions, isCommandPending } = ctx

  return useMemo(
    () => ({
      isPending: isCommandPending,
      sendCommand,
      start: (args: {
        phase: TimerPhase
        mode?: TimerMode
        durationSeconds?: number
        taskId?: string | null
        intent?: string | null
      }) =>
        sendCommand({
          type: 'START',
          phase: args.phase,
          mode: args.mode,
          durationSeconds: args.durationSeconds,
          taskId: args.taskId,
          intent: args.intent,
        }),
      pause: () => sendCommand({ type: 'PAUSE' }),
      resume: () => sendCommand({ type: 'RESUME' }),
      extend: (extendSeconds = 300) => sendCommand({ type: 'EXTEND', extendSeconds }),
      finish: () => sendCommand({ type: 'FINISH' }),
      discard: (expected?: { expectedSessionId?: string | null; expectedVersion?: number }) =>
        sendCommand({
          type: 'DISCARD',
          expectedSessionId: expected?.expectedSessionId,
          expectedVersion: expected?.expectedVersion,
        }),
      switchTask: (taskId: string | null) => sendCommand({ type: 'SWITCH_TASK', taskId }),
      excludeAway,
      setStartBlocked,
      incrementDistractions,
    }),
    [sendCommand, excludeAway, setStartBlocked, incrementDistractions, isCommandPending],
  )
}
