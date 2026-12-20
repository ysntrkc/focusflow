import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, render, screen, waitFor } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import { setAccessToken } from '../api/client'
import type { TimerCommand, TimerSnapshot } from '../api/timer'
import { AuthProvider, useAuth } from '../auth/AuthProvider'
import { NoticeProvider } from '../shell/NoticeContext'
import {
  apiUrl,
  createIdleEventsResponse,
  defaultSettings,
  makeTimerSnapshot,
  tokens,
  user,
} from '../test/fixtures'
import { resetClockOffset } from './clock'
import { applyOfflineCommand, offlineTimerKey, readCachedTimerSnapshot, readOfflineTimerStore } from './offline'
import { TimerProvider, useRemaining, useTimer, useTimerCommands } from './TimerProvider'

const server = setupServer(
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
  http.get(apiUrl('/sessions'), () => HttpResponse.json([])),
)

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  cleanup()
  resetClockOffset()
  setAccessToken(null)
  Object.defineProperty(document, 'visibilityState', {
    configurable: true,
    value: 'visible',
  })
  vi.useRealTimers()
  vi.restoreAllMocks()
  server.resetHandlers()
})
afterAll(() => server.close())

test('aborts in-flight timer commands on sign-out and rejects late responses from contaminating another user cache (#1)', async () => {
  const userA = { ...user, id: 'user-a', email: 'a@example.com' }
  const userB = { ...user, id: 'user-b', email: 'b@example.com' }

  const snapshotA = makeTimerSnapshot({
    version: 10,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId: 'sess-a',
    endsAt: new Date(Date.now() + 20 * 60 * 1000).toISOString(),
  })
  const lateResponseFromA = makeTimerSnapshot({
    version: 99,
    status: 'PAUSED',
    phase: 'FOCUS',
    sessionId: 'sess-a',
    pausedRemainingSeconds: 333,
  })
  const snapshotB = makeTimerSnapshot({
    version: 1,
    status: 'IDLE',
    phase: 'FOCUS',
  })

  let activeAccount: 'a' | 'b' = 'a'
  let capturedSignal: AbortSignal | undefined
  let resolveLateCommand!: () => void
  const commandStarted = new Promise<void>((resolve) => {
    server.use(
      http.post(apiUrl('/auth/refresh'), () =>
        HttpResponse.json({
          ...tokens,
          accessToken: activeAccount === 'a' ? 'token-a' : 'token-b',
          user: activeAccount === 'a' ? userA : userB,
        }),
      ),
      http.post(apiUrl('/auth/logout'), () => new HttpResponse(null, { status: 204 })),
      http.post(apiUrl('/auth/login'), () => {
        activeAccount = 'b'
        return HttpResponse.json({
          ...tokens,
          accessToken: 'token-b',
          user: userB,
        })
      }),
      http.get(apiUrl('/timer'), () =>
        HttpResponse.json(activeAccount === 'a' ? snapshotA : snapshotB),
      ),
      http.get(apiUrl('/events'), () =>
        createIdleEventsResponse(activeAccount === 'a' ? snapshotA : snapshotB),
      ),
      http.post(apiUrl('/timer/commands'), async ({ request }) => {
        capturedSignal = request.signal
        resolve()
        await new Promise<void>((done) => {
          resolveLateCommand = done
        })
        return HttpResponse.json(lateResponseFromA)
      }),
    )
  })

  let triggerPause: (() => Promise<TimerSnapshot | null>) | undefined
  let authApi: ReturnType<typeof useAuth> | undefined

  function TimerConsumer() {
    const { snapshot } = useTimer()
    const commands = useTimerCommands()
    triggerPause = commands.pause
    return (
      <p data-testid="timer-state">
        {snapshot ? `${snapshot.status}:v${snapshot.version}` : 'loading'}
      </p>
    )
  }

  function Shell() {
    const auth = useAuth()
    authApi = auth
    if (!auth.user) return <p>signed-out</p>
    return (
      <NoticeProvider>
        <TimerProvider>
          <TimerConsumer />
        </TimerProvider>
      </NoticeProvider>
    )
  }

  const queryClient = new QueryClient()
  render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <Shell />
      </AuthProvider>
    </QueryClientProvider>,
  )

  await waitFor(() => {
    expect(screen.getByTestId('timer-state')).toHaveTextContent('RUNNING:v10')
  })

  // Start a command as user A that stays in flight while A signs out.
  let pendingCommand!: Promise<TimerSnapshot | null>
  act(() => {
    pendingCommand = triggerPause!()
  })
  await commandStarted
  expect(capturedSignal?.aborted).toBe(false)

  // User A signs out -> TimerProvider unmounts and aborts A's in-flight command.
  await act(async () => {
    await authApi!.signOut()
  })
  expect(await screen.findByText('signed-out')).toBeVisible()
  expect(capturedSignal?.aborted).toBe(true)

  // User B signs in and loads B's v1 IDLE timer.
  await act(async () => {
    await authApi!.signIn({ email: userB.email, password: 'password' })
  })
  await waitFor(() => {
    expect(screen.getByTestId('timer-state')).toHaveTextContent('IDLE:v1')
  })

  // Even after A's late v99 response resolves, B's v1 cache must remain untouched.
  resolveLateCommand()
  await expect(pendingCommand).resolves.toBeNull()
  expect(screen.getByTestId('timer-state')).toHaveTextContent('IDLE:v1')
  queryClient.clear()
})

test('resynchronizes monotonic server time immediately on visibilitychange refetch (#8)', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  let currentServerTime = '2026-12-15T10:00:00.000Z'
  const endsAt = '2026-12-15T10:15:00.000Z'

  server.use(
    http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
    http.get(apiUrl('/timer'), () =>
      HttpResponse.json(makeTimerSnapshot({
        version: 1,
        status: 'RUNNING',
        phase: 'FOCUS',
        sessionId: 'sess-clock',
        endsAt,
        serverTime: currentServerTime,
      })),
    ),
    http.get(apiUrl('/events'), () =>
      createIdleEventsResponse(makeTimerSnapshot({
        version: 1,
        status: 'RUNNING',
        phase: 'FOCUS',
        sessionId: 'sess-clock',
        endsAt,
        serverTime: currentServerTime,
      })),
    ),
  )

  function RemainingProbe() {
    const remaining = useRemaining()
    return <p data-testid="remaining">{remaining}</p>
  }

  const queryClient = new QueryClient()
  render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <NoticeProvider>
          <TimerProvider>
            <RemainingProbe />
          </TimerProvider>
        </NoticeProvider>
      </AuthProvider>
    </QueryClientProvider>,
  )

  await waitFor(() => {
    expect(Number(screen.getByTestId('remaining').textContent)).toBeGreaterThanOrEqual(898)
  })

  // Jump device wall clock forward 10 minutes: countdown must NOT drop by 600s.
  vi.setSystemTime(new Date('2026-12-15T10:10:00.000Z'))
  await act(async () => {
    await vi.advanceTimersByTimeAsync(250)
  })
  expect(Number(screen.getByTestId('remaining').textContent)).toBeGreaterThanOrEqual(895)

  // Simulate waking from 5 minutes of sleep: visibilitychange refetches a fresh serverTime sample.
  currentServerTime = '2026-12-15T10:05:00.000Z'
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' })
  act(() => { document.dispatchEvent(new Event('visibilitychange')) })
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' })
  act(() => { document.dispatchEvent(new Event('visibilitychange')) })

  await waitFor(() => {
    const remaining = Number(screen.getByTestId('remaining').textContent)
    expect(remaining).toBeLessThanOrEqual(601)
    expect(remaining).toBeGreaterThanOrEqual(595)
  })
  queryClient.clear()
})

test('isolates countdown ticks into useRemaining() so snapshot and command consumers do not re-render on ticks and refetch stays stable (#12)', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const running = makeTimerSnapshot({
    version: 3,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId: 'sess-perf',
    endsAt: '2026-12-15T10:10:00.000Z',
    serverTime: '2026-12-15T10:00:00.000Z',
  })

  server.use(
    http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
    http.get(apiUrl('/timer'), () => HttpResponse.json(running)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(running)),
  )

  let snapshotRenders = 0
  let commandsRenders = 0
  let remainingRenders = 0
  const refetchRefs = new Set<() => Promise<unknown>>()

  function SnapshotProbe() {
    snapshotRenders += 1
    const { snapshot, refetch } = useTimer()
    refetchRefs.add(refetch)
    return <p data-testid="snap">{snapshot?.status ?? 'none'}</p>
  }

  function CommandsProbe() {
    commandsRenders += 1
    const commands = useTimerCommands()
    return <p data-testid="cmd">{commands.isPending ? 'busy' : 'ready'}</p>
  }

  function RemainingProbe() {
    remainingRenders += 1
    const remaining = useRemaining()
    return <p data-testid="rem">{remaining}</p>
  }

  const queryClient = new QueryClient()
  render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <NoticeProvider>
          <TimerProvider>
            <SnapshotProbe />
            <CommandsProbe />
            <RemainingProbe />
          </TimerProvider>
        </NoticeProvider>
      </AuthProvider>
    </QueryClientProvider>,
  )

  await waitFor(() => {
    expect(screen.getByTestId('snap')).toHaveTextContent('RUNNING')
  })

  // Let initial mount/sync settle.
  await act(async () => {
    await Promise.resolve()
  })

  const baseSnapshotRenders = snapshotRenders
  const baseCommandsRenders = commandsRenders
  const baseRemainingRenders = remainingRenders
  const baseRefetchCount = refetchRefs.size
  const initialRemaining = Number(screen.getByTestId('rem').textContent)

  // Advance 2 full seconds (eight 250ms ticks).
  await act(async () => {
    await vi.advanceTimersByTimeAsync(2_000)
  })

  // Snapshot and command consumers must NOT re-render on ticks; refetch stays identical.
  expect(snapshotRenders).toBe(baseSnapshotRenders)
  expect(commandsRenders).toBe(baseCommandsRenders)
  expect(refetchRefs.size).toBe(baseRefetchCount)

  // Only the countdown consumer updates, and only when the displayed second changes (<= 3, never 8).
  const nextRemaining = Number(screen.getByTestId('rem').textContent)
  expect(nextRemaining).toBeLessThan(initialRemaining)
  expect(remainingRenders - baseRemainingRenders).toBeGreaterThanOrEqual(1)
  expect(remainingRenders - baseRemainingRenders).toBeLessThanOrEqual(3)

  queryClient.clear()
})

test('caches only snapshots that pass the version guard across stream events and delayed GET refetches (#8)', async () => {
  const v5 = makeTimerSnapshot({
    version: 5,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId: 'sess-v5',
    startedAt: '2026-12-15T10:00:00.000Z',
    segmentStartedAt: '2026-12-15T10:00:00.000Z',
    endsAt: '2026-12-15T10:25:00.000Z',
    serverTime: '2026-12-15T10:00:00.000Z',
  })
  const staleV4 = makeTimerSnapshot({
    version: 4,
    status: 'PAUSED',
    phase: 'FOCUS',
    sessionId: 'sess-stale-v4',
    pausedRemainingSeconds: 600,
    serverTime: '2026-12-15T09:59:00.000Z',
  })
  const v6 = makeTimerSnapshot({
    version: 6,
    status: 'PAUSED',
    phase: 'FOCUS',
    sessionId: 'sess-v5',
    pausedRemainingSeconds: 1200,
    serverTime: '2026-12-15T10:05:00.000Z',
  })

  const encoder = new TextEncoder()
  let pushEvent!: (snapshot: TimerSnapshot) => void
  let getResponse: TimerSnapshot = v5

  server.use(
    http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
    http.get(apiUrl('/timer'), () => HttpResponse.json(getResponse)),
    http.get(apiUrl('/events'), () => {
      const stream = new ReadableStream<Uint8Array>({
        start(controller) {
          pushEvent = (snap: TimerSnapshot) => {
            controller.enqueue(encoder.encode(`event: timer\ndata: ${JSON.stringify(snap)}\n\n`))
          }
          pushEvent(v5)
        },
      })
      return new Response(stream, {
        status: 200,
        headers: { 'Content-Type': 'text/event-stream' },
      })
    }),
  )

  let refetchTimer!: () => Promise<unknown>
  function Probe() {
    const { snapshot, refetch } = useTimer()
    refetchTimer = refetch
    return (
      <p data-testid="state">
        {snapshot ? `${snapshot.sessionId ?? 'none'}:v${snapshot.version}` : 'loading'}
      </p>
    )
  }

  const queryClient = new QueryClient()
  render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <NoticeProvider>
          <TimerProvider>
            <Probe />
          </TimerProvider>
        </NoticeProvider>
      </AuthProvider>
    </QueryClientProvider>,
  )

  await waitFor(() => {
    expect(screen.getByTestId('state')).toHaveTextContent('sess-v5:v5')
  })
  expect(readCachedTimerSnapshot(user.id)?.version).toBe(5)
  expect(readCachedTimerSnapshot(user.id)?.sessionId).toBe('sess-v5')

  // 1. Stale stream event (v4 < v5) must NOT overwrite the cached snapshot.
  act(() => {
    pushEvent(staleV4)
  })
  await act(async () => {
    await Promise.resolve()
    await Promise.resolve()
  })
  expect(screen.getByTestId('state')).toHaveTextContent('sess-v5:v5')
  expect(readCachedTimerSnapshot(user.id)?.version).toBe(5)
  expect(readCachedTimerSnapshot(user.id)?.sessionId).toBe('sess-v5')

  // 2. Delayed GET /timer returning stale v4 must NOT overwrite the cached snapshot either.
  getResponse = staleV4
  await act(async () => {
    await refetchTimer()
  })
  expect(screen.getByTestId('state')).toHaveTextContent('sess-v5:v5')
  expect(readCachedTimerSnapshot(user.id)?.version).toBe(5)
  expect(readCachedTimerSnapshot(user.id)?.sessionId).toBe('sess-v5')

  // 3. Newer accepted snapshot (v6 > v5) DOES update the cached snapshot.
  act(() => {
    pushEvent(v6)
  })
  await waitFor(() => {
    expect(screen.getByTestId('state')).toHaveTextContent('sess-v5:v6')
  })
  expect(readCachedTimerSnapshot(user.id)?.version).toBe(6)

  window.localStorage.clear()
  queryClient.clear()
})

test.each([
  { first: 'network', versions: [1, 1], succeeds: true },
  { first: 'offline', versions: [1, 1], succeeds: true },
  { first: 'conflict', versions: [1, 2], succeeds: true },
  { first: 'ended', versions: [1], succeeds: false },
  { first: 'invalid', versions: [1], succeeds: false },
  { first: 'offline initially', versions: [], succeeds: false },
])('handles $first when excluding time online', async ({ first, versions, succeeds }) => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:03:00Z'))
  const sessionId = '019b0000-0000-7000-8000-000000000001'
  const startedAt = '2026-12-15T10:00:00Z'
  const from = '2026-12-15T10:01:00Z'
  const to = '2026-12-15T10:02:00Z'
  const snapshot = makeTimerSnapshot({
    version: 1,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId,
    startedAt,
    segmentStartedAt: startedAt,
    endsAt: '2026-12-15T10:25:00Z',
    serverTime: '2026-12-15T10:03:00Z',
  })
  const calls: TimerCommand[] = []
  let online = first !== 'offline initially'
  vi.spyOn(navigator, 'onLine', 'get').mockImplementation(() => online)
  server.use(
    http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
    http.get(apiUrl('/timer'), () => HttpResponse.json(snapshot)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(snapshot)),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      calls.push(await request.json() as TimerCommand)
      if (calls.length === 1) {
        if (first === 'network') return HttpResponse.error()
        if (first === 'offline') {
          online = false
          window.dispatchEvent(new Event('offline'))
          return HttpResponse.error()
        }
        if (first === 'conflict') {
          return HttpResponse.json({ snapshot: { ...snapshot, version: 2 } }, { status: 409 })
        }
        if (first === 'ended') {
          return HttpResponse.json({
            snapshot: { ...snapshot, version: 2, status: 'IDLE', sessionId: null },
          }, { status: 409 })
        }
        if (first === 'invalid') return HttpResponse.json({ code: 'INVALID_EXCLUDE' }, { status: 422 })
      }
      return HttpResponse.json({ ...snapshot, version: versions.at(-1)! + 1 })
    }),
  )

  let excludeAway!: ReturnType<typeof useTimerCommands>['excludeAway']
  function Probe() {
    const timer = useTimer()
    excludeAway = useTimerCommands().excludeAway
    return <><p>{timer.snapshot?.sessionId}</p><p>{String(timer.canExclude)}</p></>
  }

  const queryClient = new QueryClient()
  render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <NoticeProvider>
          <TimerProvider>
            <Probe />
          </TimerProvider>
        </NoticeProvider>
      </AuthProvider>
    </QueryClientProvider>,
  )

  await screen.findByText(sessionId)
  expect(screen.getByText(String(online))).toBeInTheDocument()
  let result!: ReturnType<typeof excludeAway>
  act(() => {
    result = excludeAway(sessionId, from, to)
  })
  if (first === 'offline') {
    await screen.findByText('false')
    expect(calls).toHaveLength(1)
    expect(readOfflineTimerStore(user.id).outbox).toBeNull()
    act(() => {
      online = true
      window.dispatchEvent(new Event('online'))
    })
  }
  await act(async () => {
    if (succeeds) {
      await expect(result).resolves.toMatchObject({ version: versions.at(-1)! + 1 })
    } else {
      await expect(result).resolves.toBeNull()
    }
  })
  expect(calls.map((call) => call.expectedVersion)).toEqual(versions)
  for (const call of calls) {
    expect(call).toMatchObject({ type: 'EXCLUDE', sessionId, from, to, commandId: calls[0]!.commandId })
  }
  expect(readOfflineTimerStore(user.id).outbox).toBeNull()
  queryClient.clear()
})

test('disables canExclude when an offline outbox or failed offline sync exists and refuses offline EXCLUDE', async () => {
  const sessionId = '019b0000-0000-7000-8000-000000000001'
  const startedAt = '2026-12-15T10:00:00Z'
  const from = '2026-12-15T10:01:00Z'
  const to = '2026-12-15T10:02:00Z'
  const snapshot = makeTimerSnapshot({
    version: 1,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId,
    startedAt,
    segmentStartedAt: startedAt,
    endsAt: '2026-12-15T10:25:00Z',
    serverTime: '2026-12-15T10:03:00Z',
  })

  await expect(
    applyOfflineCommand(
      user.id,
      snapshot,
      {
        commandId: '019b0000-0000-7000-8000-000000000999',
        type: 'EXCLUDE',
        expectedVersion: 1,
        sessionId,
        from,
        to,
      },
      Date.parse('2026-12-15T10:03:00Z'),
      4,
    ),
  ).rejects.toThrow(/online-only/i)
  expect(readOfflineTimerStore(user.id).outbox).toBeNull()

  window.localStorage.setItem(
    offlineTimerKey(user.id),
    JSON.stringify({
      outbox: null,
      failed: [
        {
          syncId: '019b0000-0000-7000-8000-000000000888',
          failedAt: '2026-12-15T10:02:00Z',
          detail: 'Rejected',
          payload: {
            syncId: '019b0000-0000-7000-8000-000000000888',
            baseVersion: 1,
            appliedCommandIds: [],
            deviceNow: '2026-12-15T10:02:00Z',
            sessions: [],
            live: {
              status: 'IDLE',
              phase: 'FOCUS',
              sessionId: null,
              taskId: null,
              startedAt: null,
              endsAt: null,
              pausedRemainingSeconds: null,
              pausedRemainingMillis: null,
              segments: [],
              segmentStartedAt: null,
              intent: null,
              longBreakEvery: null,
              cycleIndex: 0,
              suggestedNextPhase: 'FOCUS',
            },
          },
        },
      ],
    }),
  )

  const commandSpy = vi.fn(() => HttpResponse.json(snapshot))
  server.use(
    http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
    http.get(apiUrl('/timer'), () => HttpResponse.json(snapshot)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(snapshot)),
    http.post(apiUrl('/timer/commands'), commandSpy),
  )

  let excludeAway!: ReturnType<typeof useTimerCommands>['excludeAway']
  function Probe() {
    const timer = useTimer()
    excludeAway = useTimerCommands().excludeAway
    return (
      <>
        <p data-testid="session">{timer.snapshot?.sessionId}</p>
        <p data-testid="can-exclude">{String(timer.canExclude)}</p>
      </>
    )
  }

  const queryClient = new QueryClient()
  render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <NoticeProvider>
          <TimerProvider>
            <Probe />
          </TimerProvider>
        </NoticeProvider>
      </AuthProvider>
    </QueryClientProvider>,
  )

  await waitFor(() => {
    expect(screen.getByTestId('session')).toHaveTextContent(sessionId)
  })
  expect(screen.getByTestId('can-exclude')).toHaveTextContent('false')

  await act(async () => {
    await expect(excludeAway(sessionId, from, to)).resolves.toBeNull()
  })
  expect(commandSpy).not.toHaveBeenCalled()
  window.localStorage.clear()
  queryClient.clear()
})
