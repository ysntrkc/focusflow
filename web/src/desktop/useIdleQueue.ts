import { useQueryClient } from '@tanstack/react-query'
import { useCallback, useEffect, useRef, useState } from 'react'
import { isNetworkFailure } from '../api/client'
import { queryKeys } from '../api/queries'
import { excludeSession, getSession, type TimerSnapshot } from '../api/timer'
import { useAuth } from '../auth/AuthProvider'
import { isNativeApp, onIdleReturned, type IdleReturnedEvent } from '../native'
import { serverNow } from '../timer/clock'
import { useTimer, useTimerCommands } from '../timer/TimerProvider'

export interface IdleSpanItem {
  id: number
  sessionId: string
  fromMs: number
  toMs: number
  fromIso: string
  toIso: string
  minutes: number
}

export type IdleSheetStep = 'prompt' | 'fallback'

export function convertIdleEventToServerSpan(
  event: IdleReturnedEvent,
): Omit<IdleSpanItem, 'id'> | null {
  if (
    !event.sessionId
    || !Number.isFinite(event.fromEpochMs)
    || !Number.isFinite(event.toEpochMs)
    || event.toEpochMs <= event.fromEpochMs
  ) {
    return null
  }
  const nowEpoch = Date.now()
  const nowServer = serverNow()
  const fromMs = Math.round(nowServer + (event.fromEpochMs - nowEpoch))
  const toMs = Math.round(nowServer + (event.toEpochMs - nowEpoch))
  if (toMs <= fromMs) return null

  return {
    sessionId: event.sessionId,
    fromMs,
    toMs,
    fromIso: new Date(fromMs).toISOString(),
    toIso: new Date(toMs).toISOString(),
    minutes: Math.max(1, Math.round((toMs - fromMs) / 60_000)),
  }
}

function isSameActiveFocus(snapshot: TimerSnapshot | undefined, sessionId: string): boolean {
  return Boolean(
    snapshot
    && (snapshot.status === 'RUNNING' || snapshot.status === 'PAUSED')
    && snapshot.phase === 'FOCUS'
    && snapshot.sessionId === sessionId,
  )
}

export function useIdleQueue() {
  const queryClient = useQueryClient()
  const { user } = useAuth()
  const userId = user?.id ?? null
  const { snapshot, canExclude } = useTimer()
  const commands = useTimerCommands()

  const [queue, setQueue] = useState<IdleSpanItem[]>([])
  const [step, setStep] = useState<IdleSheetStep>('prompt')
  const [isSubmitting, setIsSubmitting] = useState(false)

  const nextIdRef = useRef(1)
  const mountedRef = useRef(true)
  const canExcludeRef = useRef(canExclude)
  const snapshotRef = useRef(snapshot)
  const activeUserIdRef = useRef(userId)

  useEffect(() => {
    mountedRef.current = true
    return () => {
      mountedRef.current = false
    }
  }, [])

  useEffect(() => {
    canExcludeRef.current = canExclude
  }, [canExclude])

  useEffect(() => {
    snapshotRef.current = snapshot
  }, [snapshot])

  useEffect(() => {
    activeUserIdRef.current = userId
    setQueue([])
    setStep('prompt')
    setIsSubmitting(false)
  }, [userId])

  useEffect(() => {
    if (!isNativeApp() || !userId) return
    return onIdleReturned((event) => {
      if (!mountedRef.current || activeUserIdRef.current !== userId) return
      const span = convertIdleEventToServerSpan(event)
      if (!span) return
      const id = nextIdRef.current++
      setQueue((prev) => [...prev, { id, ...span }])
    })
  }, [userId])

  const current = queue[0] ?? null

  const popHead = useCallback((itemId: number) => {
    setQueue((prev) => (prev[0]?.id === itemId ? prev.slice(1) : prev))
    setStep('prompt')
  }, [])

  const keepCurrent = useCallback(() => {
    if (!current || isSubmitting) return
    popHead(current.id)
  }, [current, isSubmitting, popHead])

  const acknowledgeFallback = useCallback(() => {
    if (!current || isSubmitting) return
    popHead(current.id)
  }, [current, isSubmitting, popHead])

  const excludeCurrent = useCallback(async () => {
    if (!current || isSubmitting || !canExcludeRef.current) return
    const item = current
    const itemUserId = activeUserIdRef.current
    setIsSubmitting(true)

    const isStale = () => !mountedRef.current || activeUserIdRef.current !== itemUserId

    try {
      const currentSnapshot =
        queryClient.getQueryData<TimerSnapshot>(queryKeys.timer) ?? snapshotRef.current

      // Path 1: same focus is still RUNNING or PAUSED on the server.
      if (isSameActiveFocus(currentSnapshot, item.sessionId)) {
        const result = await commands.excludeAway(item.sessionId, item.fromIso, item.toIso)
        if (isStale()) return
        if (result !== null) {
          popHead(item.id)
          return
        }
        if (!canExcludeRef.current) {
          return
        }
        const refreshedSnapshot = queryClient.getQueryData<TimerSnapshot>(queryKeys.timer)
        if (isSameActiveFocus(refreshedSnapshot, item.sessionId)) {
          setStep('fallback')
          return
        }
        // Session ended on the server while EXCLUDE was in flight: fall through to Path 2.
      }

      // Path 2: session has ended; check GET /sessions/{id} for a counted LIVE session.
      try {
        const session = await getSession(item.sessionId)
        if (isStale()) return
        if (session.source !== 'LIVE' || session.overlaps) {
          setStep('fallback')
          return
        }
        await excludeSession(session.id, session.version, {
          from: item.fromIso,
          to: item.toIso,
        })
        if (isStale()) return
        void queryClient.invalidateQueries({ queryKey: queryKeys.allSessions })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
        popHead(item.id)
      } catch (error: unknown) {
        if (isStale()) return
        const isOfflineError =
          isNetworkFailure(error)
          && (!canExcludeRef.current || (typeof navigator !== 'undefined' && navigator.onLine === false))
        if (isOfflineError) {
          return
        }
        setStep('fallback')
      }
    } finally {
      if (mountedRef.current && activeUserIdRef.current === itemUserId) {
        setIsSubmitting(false)
      }
    }
  }, [current, isSubmitting, queryClient, commands, popHead])

  return {
    current,
    queuedCount: queue.length,
    step,
    canExclude,
    isSubmitting,
    keepCurrent,
    excludeCurrent,
    acknowledgeFallback,
  }
}
