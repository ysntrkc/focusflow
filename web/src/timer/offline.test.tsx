import { act, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import type { OfflineSyncRequest, TimerCommand } from '../api/timer'
import {
  apiUrl,
  createIdleEventsResponse,
  defaultSettings,
  makeTimerSnapshot,
  tokens,
} from '../test/fixtures'
import { renderApp } from '../test/renderApp'
import {
  applyOfflineCommand,
  expireOfflineTimer,
  flushOfflineTimer,
  OFFLINE_STORAGE_ERROR_NOTICE,
  OFFLINE_SYNC_FAILED_TITLE,
  OFFLINE_SYNC_SEPARATE_NOTICE,
  offlineTimerKey,
  readOfflineTimerStore,
} from './offline'
import { PRESENCE_INTERVAL_MS } from './TimerProvider'
import { user } from '../test/fixtures'

const UUIDV7_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
  http.get(apiUrl('/sessions'), () => HttpResponse.json([])),
  http.post(apiUrl('/timer/presence'), () => new HttpResponse(null, { status: 204 })),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  window.localStorage.clear()
  Object.defineProperty(document, 'visibilityState', {
    configurable: true,
    value: 'visible',
  })
  Object.defineProperty(navigator, 'onLine', {
    configurable: true,
    value: true,
  })
  vi.useRealTimers()
  vi.restoreAllMocks()
  server.resetHandlers()
})
afterAll(() => server.close())

test('runs START locally on network failure, handles PAUSE/RESUME offline, and sends one frozen offline-sync on reconnect', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const initial = makeTimerSnapshot({
    version: 3,
    status: 'IDLE',
    phase: 'FOCUS',
    serverTime: '2026-12-15T10:00:00.000Z',
  })

  const commandCalls: TimerCommand[] = []
  const syncPayloads: OfflineSyncRequest[] = []

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(initial)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(initial)),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      commandCalls.push(await request.json() as TimerCommand)
      return HttpResponse.error()
    }),
    http.post(apiUrl('/timer/offline-sync'), async ({ request }) => {
      const body = await request.json() as OfflineSyncRequest
      syncPayloads.push(body)
      return HttpResponse.json({
        result: 'ADOPTED',
        snapshot: makeTimerSnapshot({
          version: 4,
          status: body.live.status,
          phase: body.live.phase,
          sessionId: body.live.sessionId ?? null,
          startedAt: body.live.startedAt ?? null,
          endsAt: body.live.endsAt ?? null,
          segments: body.live.segments,
          segmentStartedAt: body.live.segmentStartedAt ?? null,
          longBreakEvery: body.live.longBreakEvery ?? 4,
          serverTime: '2026-12-15T10:03:00.000Z',
        }),
      })
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/focus')

  await visitor.click(await screen.findByRole('button', { name: 'Odaklan' }))

  // START failed with network error -> runs locally with Çevrimdışı mark.
  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()
  expect(screen.getByText('Çevrimdışı')).toBeVisible()
  expect(commandCalls).toHaveLength(1)
  const failedStartId = commandCalls[0]!.commandId

  // Advance 2 minutes and PAUSE offline (must NOT hit /timer/commands).
  await act(async () => {
    await vi.advanceTimersByTimeAsync(2 * 60 * 1000)
  })
  await visitor.click(screen.getByRole('button', { name: 'Duraklat' }))
  expect(await screen.findByRole('button', { name: 'Devam et' })).toBeVisible()
  expect(commandCalls).toHaveLength(1)

  // Advance 1 minute and RESUME offline.
  await act(async () => {
    await vi.advanceTimersByTimeAsync(60 * 1000)
  })
  await visitor.click(screen.getByRole('button', { name: 'Devam et' }))
  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()
  expect(commandCalls).toHaveLength(1)

  // Reconnect: fire both online and visibilitychange simultaneously -> only ONE offline-sync sent!
  act(() => {
    window.dispatchEvent(new Event('online'))
    document.dispatchEvent(new Event('visibilitychange'))
  })

  await waitFor(() => {
    expect(syncPayloads).toHaveLength(1)
  })

  const synced = syncPayloads[0]!
  expect(synced.syncId).toMatch(UUIDV7_PATTERN)
  expect(synced.baseVersion).toBe(3)
  expect(synced.appliedCommandIds).toHaveLength(3)
  expect(synced.appliedCommandIds[0]).toBe(failedStartId)
  expect(synced.live.status).toBe('RUNNING')
  expect(synced.live.segments).toHaveLength(1)

  await waitFor(() => {
    expect(screen.queryByText('Çevrimdışı')).toBeNull()
  })
})

test('lost-response sync retry reuses the frozen payload and preserves work done after the first sync', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const initial = makeTimerSnapshot({
    version: 1,
    status: 'IDLE',
    phase: 'FOCUS',
    serverTime: '2026-12-15T10:00:00.000Z',
  })

  const syncRequests: OfflineSyncRequest[] = []
  let failFirstSync = true

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(initial)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(initial)),
    http.post(apiUrl('/timer/commands'), () => HttpResponse.error()),
    http.post(apiUrl('/timer/offline-sync'), async ({ request }) => {
      const body = await request.json() as OfflineSyncRequest
      syncRequests.push(body)

      if (failFirstSync) {
        failFirstSync = false
        // Simulate server accepting sync #1, then response lost on network.
        return HttpResponse.error()
      }

      if (syncRequests.length === 2) {
        // Retry of frozen sync #1 returns ALREADY_APPLIED with version 2 (RUNNING).
        return HttpResponse.json({
          result: 'ALREADY_APPLIED',
          snapshot: makeTimerSnapshot({
            version: 2,
            status: 'RUNNING',
            phase: 'FOCUS',
            sessionId: body.live.sessionId ?? null,
            startedAt: body.live.startedAt ?? null,
            endsAt: body.live.endsAt ?? null,
            segmentStartedAt: body.live.segmentStartedAt ?? null,
            longBreakEvery: 4,
            serverTime: '2026-12-15T10:02:00.000Z',
          }),
        })
      }

      // Follow-up sync #2 carries the PAUSE performed after sync #1 was frozen.
      return HttpResponse.json({
        result: 'ADOPTED',
        snapshot: makeTimerSnapshot({
          version: 3,
          status: 'PAUSED',
          phase: 'FOCUS',
          sessionId: body.live.sessionId ?? null,
          startedAt: body.live.startedAt ?? null,
          pausedRemainingSeconds: body.live.pausedRemainingSeconds ?? 1380,
          segments: body.live.segments,
          longBreakEvery: 4,
          serverTime: '2026-12-15T10:02:00.000Z',
        }),
      })
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/focus')

  // Go offline on START.
  await visitor.click(await screen.findByRole('button', { name: 'Odaklan' }))
  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()

  // First sync attempt fails with network error (response lost), freezing sync #1.
  act(() => {
    window.dispatchEvent(new Event('online'))
  })
  await waitFor(() => {
    expect(syncRequests).toHaveLength(1)
  })

  // While still offline, user pauses 2 minutes later.
  await act(async () => {
    await vi.advanceTimersByTimeAsync(2 * 60 * 1000)
  })
  await visitor.click(screen.getByRole('button', { name: 'Duraklat' }))
  expect(await screen.findByRole('button', { name: 'Devam et' })).toBeVisible()

  // Reconnect again: must first resend exact frozen sync #1, then send sync #2 with the PAUSE!
  act(() => {
    window.dispatchEvent(new Event('online'))
  })

  await waitFor(() => {
    expect(syncRequests).toHaveLength(3)
  })

  const firstAttempt = syncRequests[0]!
  const retryAttempt = syncRequests[1]!
  const followUpSync = syncRequests[2]!

  // Frozen payload & syncId are identical on retry.
  expect(retryAttempt).toEqual(firstAttempt)
  expect(retryAttempt.live.status).toBe('RUNNING')
  expect(retryAttempt.appliedCommandIds).toHaveLength(1)

  // Follow-up sync carries ONLY the post-sync PAUSE with new syncId and preserves previous baseVersion.
  expect(followUpSync.syncId).not.toBe(firstAttempt.syncId)
  expect(followUpSync.baseVersion).toBe(1)
  expect(followUpSync.appliedCommandIds).toHaveLength(1)
  expect(followUpSync.appliedCommandIds[0]).not.toBe(firstAttempt.appliedCommandIds[0])
  expect(followUpSync.live.status).toBe('PAUSED')
  // The server needs the exact remainder for a paused upload; seconds are rounded for display.
  expect(Number.isInteger(followUpSync.live.pausedRemainingMillis)).toBe(true)

  // Final UI reflects PAUSED and synced (no Çevrimdışı mark).
  expect(screen.getByRole('button', { name: 'Devam et' })).toBeVisible()
  await waitFor(() => {
    expect(screen.queryByText('Çevrimdışı')).toBeNull()
  })
})

test('422 OFFLINE_SYNC_REJECTED moves payload to failed slot, shows local times and History link, and never retries automatically', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T06:00:00.000Z')) // 09:00 in Europe/Istanbul

  const initial = makeTimerSnapshot({
    version: 1,
    status: 'IDLE',
    phase: 'FOCUS',
    serverTime: '2026-12-15T06:00:00.000Z',
  })

  let syncAttempts = 0
  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(initial)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(initial)),
    http.post(apiUrl('/timer/commands'), () => HttpResponse.error()),
    http.post(apiUrl('/timer/offline-sync'), () => {
      syncAttempts += 1
      return HttpResponse.json(
        {
          code: 'OFFLINE_SYNC_REJECTED',
          title: 'Offline sync rejected',
          detail: 'Device time is outside the allowed range',
          status: 422,
        },
        { status: 422, headers: { 'Content-Type': 'application/problem+json' } },
      )
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/focus')

  await visitor.click(await screen.findByRole('button', { name: 'Odaklan' }))
  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()

  // Finish after 10 minutes offline (09:00–09:10 Europe/Istanbul).
  await act(async () => {
    await vi.advanceTimersByTimeAsync(10 * 60 * 1000)
  })
  await visitor.click(screen.getByRole('button', { name: 'Bitir' }))

  // Trigger reconnect -> 422 OFFLINE_SYNC_REJECTED.
  act(() => {
    window.dispatchEvent(new Event('online'))
  })

  const alert = await screen.findByRole('alert')
  expect(alert).toHaveTextContent(OFFLINE_SYNC_FAILED_TITLE)
  expect(alert).toHaveTextContent('2026-12-15 09:00–09:10')
  const historyLink = screen.getByRole('link', { name: "Geçmiş'te elle ekle" })
  expect(historyLink).toHaveAttribute('href', '/history?add=1')
  expect(syncAttempts).toBe(1)

  // Firing reconnect triggers again must NEVER retry the failed payload.
  act(() => {
    window.dispatchEvent(new Event('online'))
    document.dispatchEvent(new Event('visibilitychange'))
  })
  await act(async () => {
    await vi.advanceTimersByTimeAsync(100)
  })
  expect(syncAttempts).toBe(1)
})

test('STORED_SEPARATELY shows notice pointing to History', async () => {
  const initial = makeTimerSnapshot({
    version: 1,
    status: 'IDLE',
    phase: 'FOCUS',
  })

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(initial)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(initial)),
    http.post(apiUrl('/timer/commands'), () => HttpResponse.error()),
    http.post(apiUrl('/timer/offline-sync'), () =>
      HttpResponse.json({
        result: 'STORED_SEPARATELY',
        snapshot: makeTimerSnapshot({ version: 5, status: 'IDLE', phase: 'FOCUS' }),
      }),
    ),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  await visitor.click(await screen.findByRole('button', { name: 'Odaklan' }))
  expect(await screen.findByText('Çevrimdışı')).toBeVisible()

  act(() => {
    window.dispatchEvent(new Event('online'))
  })

  expect(await screen.findByRole('status')).toHaveTextContent(OFFLINE_SYNC_SEPARATE_NOTICE)
})

test('presence pings every 45s only while RUNNING and online, across hidden tabs, and skips when PAUSED or offline', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  let current = makeTimerSnapshot({
    version: 2,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId: '01940000-0000-7000-8000-000000000333',
    startedAt: '2026-12-15T09:55:00.000Z',
    segmentStartedAt: '2026-12-15T09:55:00.000Z',
    endsAt: '2026-12-15T10:25:00.000Z',
    longBreakEvery: 4,
    serverTime: '2026-12-15T10:00:00.000Z',
  })

  let presenceCount = 0
  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(current)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(current)),
    http.post(apiUrl('/timer/presence'), () => {
      presenceCount += 1
      return new HttpResponse(null, { status: 204 })
    }),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      const cmd = await request.json() as TimerCommand
      if (cmd.type === 'PAUSE') {
        current = makeTimerSnapshot({
          version: current.version + 1,
          status: 'PAUSED',
          phase: 'FOCUS',
          sessionId: current.sessionId,
          startedAt: current.startedAt,
          pausedRemainingSeconds: 1200,
          longBreakEvery: 4,
          serverTime: '2026-12-15T10:02:00.000Z',
        })
      }
      return HttpResponse.json(current)
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/focus')
  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()

  // Advance 45s while visible -> 1 ping.
  await act(async () => {
    await vi.advanceTimersByTimeAsync(PRESENCE_INTERVAL_MS)
  })
  expect(presenceCount).toBe(1)

  // Tab hidden, advance 45s -> still pings!
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' })
  act(() => {
    document.dispatchEvent(new Event('visibilitychange'))
  })
  await act(async () => {
    await vi.advanceTimersByTimeAsync(PRESENCE_INTERVAL_MS)
  })
  expect(presenceCount).toBe(2)

  // Navigator offline -> skips ping!
  Object.defineProperty(navigator, 'onLine', { configurable: true, value: false })
  await act(async () => {
    await vi.advanceTimersByTimeAsync(PRESENCE_INTERVAL_MS)
  })
  expect(presenceCount).toBe(2)

  // Back online and PAUSE -> no more pings while PAUSED.
  Object.defineProperty(navigator, 'onLine', { configurable: true, value: true })
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' })
  await visitor.click(screen.getByRole('button', { name: 'Duraklat' }))
  expect(await screen.findByRole('button', { name: 'Devam et' })).toBeVisible()

  await act(async () => {
    await vi.advanceTimersByTimeAsync(PRESENCE_INTERVAL_MS * 2)
  })
  expect(presenceCount).toBe(2)
})

test('keeps previous baseVersion after ALREADY_APPLIED so follow-up work cannot overwrite another device timer (#1)', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const initial = makeTimerSnapshot({
    version: 1,
    status: 'IDLE',
    phase: 'FOCUS',
    serverTime: '2026-12-15T10:00:00.000Z',
  })

  const otherDeviceTimer = makeTimerSnapshot({
    version: 5,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId: '01940000-0000-7000-8000-000000000555',
    startedAt: '2026-12-15T10:01:00.000Z',
    segmentStartedAt: '2026-12-15T10:01:00.000Z',
    endsAt: '2026-12-15T10:26:00.000Z',
    longBreakEvery: 4,
    serverTime: '2026-12-15T10:02:00.000Z',
  })

  const syncRequests: OfflineSyncRequest[] = []
  let failFirstSync = true

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(initial)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(initial)),
    http.post(apiUrl('/timer/commands'), () => HttpResponse.error()),
    http.post(apiUrl('/timer/offline-sync'), async ({ request }) => {
      const body = await request.json() as OfflineSyncRequest
      syncRequests.push(body)

      if (failFirstSync) {
        failFirstSync = false
        return HttpResponse.error()
      }

      if (syncRequests.length === 2) {
        // Server already applied sync #1 earlier, and another device advanced the timer to version 5.
        return HttpResponse.json({
          result: 'ALREADY_APPLIED',
          snapshot: otherDeviceTimer,
        })
      }

      return HttpResponse.json({
        result: 'STORED_SEPARATELY',
        snapshot: otherDeviceTimer,
      })
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/focus')

  await visitor.click(await screen.findByRole('button', { name: 'Odaklan' }))
  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()

  act(() => {
    window.dispatchEvent(new Event('online'))
  })
  await waitFor(() => {
    expect(syncRequests).toHaveLength(1)
  })

  // Pause offline after first sync was frozen, while another device moved the server to version 5.
  await act(async () => {
    await vi.advanceTimersByTimeAsync(2 * 60 * 1000)
  })
  await visitor.click(screen.getByRole('button', { name: 'Duraklat' }))
  expect(await screen.findByRole('button', { name: 'Devam et' })).toBeVisible()

  act(() => {
    window.dispatchEvent(new Event('online'))
  })

  await waitFor(() => {
    expect(syncRequests).toHaveLength(3)
  })

  const followUp = syncRequests[2]!
  // Must retain previous baseVersion (1), NOT adopt other device's version (5).
  expect(followUp.baseVersion).toBe(1)
})

test('surfaces localStorage write failures on offline commands and refuses to upload without durable freeze (#3)', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const running = makeTimerSnapshot({
    version: 2,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId: '01940000-0000-7000-8000-000000000303',
    startedAt: '2026-12-15T09:50:00.000Z',
    segmentStartedAt: '2026-12-15T09:50:00.000Z',
    endsAt: '2026-12-15T10:15:00.000Z',
    longBreakEvery: 4,
    serverTime: '2026-12-15T10:00:00.000Z',
  })

  let syncCalls = 0
  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(running)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(running)),
    http.post(apiUrl('/timer/commands'), () => HttpResponse.error()),
    http.post(apiUrl('/timer/offline-sync'), () => {
      syncCalls += 1
      return HttpResponse.json({
        result: 'ADOPTED',
        snapshot: makeTimerSnapshot({ version: 3, status: 'IDLE', phase: 'FOCUS' }),
      })
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/focus')
  expect(await screen.findByRole('button', { name: 'Bitir' })).toBeVisible()

  // Simulate full localStorage when FINISH falls back to offline storage.
  const storageProto = Object.getPrototypeOf(window.localStorage) as Storage
  const setItemSpy = vi.spyOn(storageProto, 'setItem').mockImplementation(() => {
    throw new DOMException('Storage quota exceeded', 'QuotaExceededError')
  })

  await visitor.click(screen.getByRole('button', { name: 'Bitir' }))

  expect(await screen.findByRole('status')).toHaveTextContent(OFFLINE_STORAGE_ERROR_NOTICE)
  // Command must NOT look applied: timer still shows RUNNING controls and no offline outbox exists.
  expect(screen.getByRole('button', { name: 'Duraklat' })).toBeVisible()
  expect(screen.queryByText('Çevrimdışı')).toBeNull()
  expect(readOfflineTimerStore(user.id).outbox).toBeNull()

  // Restore storage, persist a real offline FINISH, then fail storage during freeze before upload.
  setItemSpy.mockRestore()
  await visitor.click(screen.getByRole('button', { name: 'Bitir' }))
  expect(await screen.findByText('Çevrimdışı')).toBeVisible()
  expect(readOfflineTimerStore(user.id).outbox?.pendingSync).toBeNull()

  vi.spyOn(storageProto, 'setItem').mockImplementation(() => {
    throw new DOMException('Storage quota exceeded', 'QuotaExceededError')
  })

  act(() => {
    window.dispatchEvent(new Event('online'))
  })

  expect(await screen.findByRole('status')).toHaveTextContent(OFFLINE_STORAGE_ERROR_NOTICE)
  // Must NOT upload when freezing pendingSync failed.
  expect(syncCalls).toBe(0)
})

test('serializes outbox mutations and sync across tabs with Web Locks and verifies pending syncId before clearing (#4)', async () => {
  const lockQueues = new Map<string, Promise<void>>()
  const requestedLocks: string[] = []

  const mockLocks = {
    request: vi.fn(<T,>(name: string, callback: () => Promise<T> | T): Promise<T> => {
      requestedLocks.push(name)
      const prev = lockQueues.get(name) ?? Promise.resolve()
      let release!: () => void
      const current = new Promise<void>((resolve) => {
        release = resolve
      })
      lockQueues.set(name, prev.then(() => current))
      return prev.then(async () => {
        try {
          return await callback()
        } finally {
          release()
        }
      })
    }),
  }

  Object.defineProperty(navigator, 'locks', {
    configurable: true,
    value: mockLocks,
  })

  try {
    const base = makeTimerSnapshot({
      version: 1,
      status: 'IDLE',
      phase: 'FOCUS',
      serverTime: '2026-12-15T10:00:00.000Z',
    })

    // Hold the per-user outbox lock (simulating another tab mutating the outbox).
    let releaseOtherTab!: () => void
    const otherTabHolding = new Promise<void>((resolve) => {
      releaseOtherTab = resolve
    })
    let otherTabAcquired!: () => void
    const otherTabReady = new Promise<void>((resolve) => {
      otherTabAcquired = resolve
    })
    const otherTabLockPromise = mockLocks.request(`ff-outbox:${user.id}`, async () => {
      otherTabAcquired()
      await otherTabHolding
    })
    await otherTabReady

    let commandDone = false
    const cmdPromise = applyOfflineCommand(
      user.id,
      base,
      {
        commandId: '01940000-0000-7000-8000-000000000701',
        type: 'START',
        expectedVersion: 1,
        sessionId: '01940000-0000-7000-8000-000000000702',
        phase: 'FOCUS',
        durationSeconds: 1500,
      },
      Date.parse('2026-12-15T10:00:00.000Z'),
      4,
    ).then((res) => {
      commandDone = true
      return res
    })

    // Must wait while another tab holds ff-outbox:<userId>.
    await Promise.resolve()
    await Promise.resolve()
    expect(commandDone).toBe(false)
    expect(requestedLocks).toContain(`ff-outbox:${user.id}`)

    releaseOtherTab()
    await otherTabLockPromise
    const applied = await cmdPromise
    expect(applied.decision).toBe('APPLIED')

    // Now simulate a sync whose HTTP response arrives after another tab already cleared and replaced pendingSync.
    let resolveHttp!: () => void
    const httpStarted = new Promise<void>((resolve) => {
      server.use(
        http.post(apiUrl('/timer/offline-sync'), async () => {
          resolve()
          await new Promise<void>((done) => {
            resolveHttp = done
          })
          return HttpResponse.json({
            result: 'ADOPTED',
            snapshot: makeTimerSnapshot({ version: 2, status: 'RUNNING', phase: 'FOCUS' }),
          })
        }),
      )
    })

    const flushPromise = flushOfflineTimer(user.id, () => Date.parse('2026-12-15T10:01:00.000Z'))
    await httpStarted

    // While HTTP is in flight, simulate another tab replacing the outbox with a different pendingSync syncId.
    const currentStore = readOfflineTimerStore(user.id)
    expect(currentStore.outbox?.pendingSync).not.toBeNull()
    const replacedSyncId = '01940000-0000-7000-8000-000000000999'
    const replacedStore = {
      ...currentStore,
      outbox: {
        ...currentStore.outbox!,
        pendingSync: {
          ...currentStore.outbox!.pendingSync!,
          payload: {
            ...currentStore.outbox!.pendingSync!.payload,
            syncId: replacedSyncId,
          },
        },
      },
    }
    window.localStorage.setItem(offlineTimerKey(user.id), JSON.stringify(replacedStore))

    resolveHttp()
    const outcome = await flushPromise
    expect(outcome.status).toBe('IDLE')
    // Must NOT clear or overwrite the newer pendingSync written by the other tab.
    expect(readOfflineTimerStore(user.id).outbox?.pendingSync?.payload.syncId).toBe(replacedSyncId)
  } finally {
    Object.defineProperty(navigator, 'locks', {
      configurable: true,
      value: undefined,
    })
  }
})

test('splits live continuation at frozen observation time on STORED_SEPARATELY so carried focus time is never resent (#5)', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const initial = makeTimerSnapshot({
    version: 1,
    status: 'IDLE',
    phase: 'FOCUS',
    serverTime: '2026-12-15T10:00:00.000Z',
  })

  const syncRequests: OfflineSyncRequest[] = []
  let resolveFirstSync!: () => void
  const firstSyncStarted = new Promise<void>((resolve) => {
    server.use(
      http.get(apiUrl('/timer'), () => HttpResponse.json(initial)),
      http.get(apiUrl('/events'), () => createIdleEventsResponse(initial)),
      http.post(apiUrl('/timer/commands'), () => HttpResponse.error()),
      http.post(apiUrl('/timer/offline-sync'), async ({ request }) => {
        const body = await request.json() as OfflineSyncRequest
        syncRequests.push(body)

        if (syncRequests.length === 1) {
          resolve()
          await new Promise<void>((done) => {
            resolveFirstSync = done
          })
          return HttpResponse.json({
            result: 'STORED_SEPARATELY',
            snapshot: makeTimerSnapshot({
              version: 5,
              status: 'IDLE',
              phase: 'FOCUS',
              serverTime: '2026-12-15T10:07:00.000Z',
            }),
          })
        }

        return HttpResponse.json({
          result: 'STORED_SEPARATELY',
          snapshot: makeTimerSnapshot({
            version: 5,
            status: 'IDLE',
            phase: 'FOCUS',
            serverTime: '2026-12-15T10:07:00.000Z',
          }),
        })
      }),
    )
  })

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/focus')

  // Start focus offline at 10:00:00.
  await visitor.click(await screen.findByRole('button', { name: 'Odaklan' }))
  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()

  // Advance 5 minutes to 10:05:00 and trigger sync #1 (held in-flight).
  await act(async () => {
    await vi.advanceTimersByTimeAsync(5 * 60 * 1000)
  })
  act(() => {
    window.dispatchEvent(new Event('online'))
  })
  await firstSyncStarted

  // While sync #1 is in flight, advance 2 more minutes to 10:07:00 and PAUSE locally.
  await act(async () => {
    await vi.advanceTimersByTimeAsync(2 * 60 * 1000)
  })
  await visitor.click(screen.getByRole('button', { name: 'Duraklat' }))
  expect(await screen.findByRole('button', { name: 'Devam et' })).toBeVisible()

  // Sync #1 resolves with STORED_SEPARATELY (carrying start..first.deviceNow).
  act(() => {
    resolveFirstSync()
  })

  await waitFor(() => {
    expect(syncRequests).toHaveLength(2)
  })

  const first = syncRequests[0]!
  const second = syncRequests[1]!

  expect(first.live.status).toBe('RUNNING')
  expect(first.live.startedAt).toBeTruthy()
  expect(Date.parse(first.deviceNow)).toBeGreaterThan(Date.parse(first.live.startedAt!) + 4 * 60 * 1000)

  // Follow-up sync #2 must split the continuation at first.deviceNow and carry ONLY post-freeze work.
  expect(second.live.status).toBe('PAUSED')
  expect(second.live.sessionId).not.toBe(first.live.sessionId)
  expect(second.live.startedAt).toBe(first.deviceNow)
  expect(second.live.segments).toHaveLength(1)
  expect(second.live.segments[0]?.startedAt).toBe(first.deviceNow)
  expect(Date.parse(second.live.segments[0]!.endedAt)).toBeGreaterThan(
    Date.parse(first.deviceNow) + 60 * 1000,
  )
})

test('enters offline state and persists local expiry when an online running timer reaches zero during a network failure (#7)', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const runningOnline = makeTimerSnapshot({
    version: 2,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId: '01940000-0000-7000-8000-000000000777',
    startedAt: '2026-12-15T10:00:00.000Z',
    segmentStartedAt: '2026-12-15T10:00:00.000Z',
    endsAt: '2026-12-15T10:05:00.000Z',
    longBreakEvery: 4,
    serverTime: '2026-12-15T10:00:00.000Z',
  })

  let failTimerGet = false
  const syncPayloads: OfflineSyncRequest[] = []

  server.use(
    http.get(apiUrl('/timer'), () => {
      if (failTimerGet) return HttpResponse.error()
      return HttpResponse.json(runningOnline)
    }),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(runningOnline)),
    http.post(apiUrl('/timer/offline-sync'), async ({ request }) => {
      const body = await request.json() as OfflineSyncRequest
      syncPayloads.push(body)
      return HttpResponse.json({
        result: 'ADOPTED',
        snapshot: makeTimerSnapshot({
          version: 3,
          status: 'IDLE',
          phase: 'FOCUS',
          cycleIndex: 1,
          suggestedNextPhase: 'SHORT_BREAK',
          lastCompletedSessionId: runningOnline.sessionId,
          serverTime: '2026-12-15T10:05:10.000Z',
        }),
      })
    }),
  )

  disposeApp = renderApp('/focus')
  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()
  expect(screen.queryByText('Çevrimdışı')).toBeNull()
  expect(readOfflineTimerStore(user.id).outbox).toBeNull()

  // Connectivity drops before deadline.
  failTimerGet = true

  // Advance clock past endsAt (5 minutes) -> expiry refetch fails with network error -> local expiry persists.
  await act(async () => {
    await vi.advanceTimersByTimeAsync(5 * 60 * 1000 + 500)
  })

  await waitFor(() => {
    expect(screen.queryByRole('button', { name: 'Duraklat' })).toBeNull()
    expect(screen.getByText('Çevrimdışı')).toBeVisible()
  })

  const store = readOfflineTimerStore(user.id)
  expect(store.outbox).not.toBeNull()
  expect(store.outbox?.baseVersion).toBe(2)
  expect(store.outbox?.state.status).toBe('IDLE')
  expect(store.outbox?.sessions).toHaveLength(1)
  expect(store.outbox?.sessions[0]?.id).toBe(runningOnline.sessionId)
  expect(store.outbox?.sessions[0]?.startedAt).toBe('2026-12-15T10:00:00Z')
  expect(store.outbox?.sessions[0]?.endedAt).toBe('2026-12-15T10:05:00Z')

  // Reconnect uploads the locally expired session.
  failTimerGet = false
  act(() => {
    window.dispatchEvent(new Event('online'))
  })

  await waitFor(() => {
    expect(syncPayloads).toHaveLength(1)
  })
  expect(syncPayloads[0]?.sessions[0]?.id).toBe(runningOnline.sessionId)
})

test('expires an offline flow session at the 3h cap as AUTO_COMPLETED with last-command cutoff and suggestedBreakSeconds', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const idle = makeTimerSnapshot({
    version: 4,
    status: 'IDLE',
    phase: 'FOCUS',
    serverTime: '2026-12-15T10:00:00.000Z',
  })
  const syncPayloads: OfflineSyncRequest[] = []

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(idle)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(idle)),
    http.post(apiUrl('/timer/commands'), () => HttpResponse.error()),
    http.post(apiUrl('/timer/offline-sync'), async ({ request }) => {
      const body = await request.json() as OfflineSyncRequest
      syncPayloads.push(body)
      return HttpResponse.json({
        result: 'ADOPTED',
        snapshot: makeTimerSnapshot({
          version: 5,
          status: 'IDLE',
          phase: 'FOCUS',
          cycleIndex: 1,
          suggestedNextPhase: 'SHORT_BREAK',
          suggestedBreakSeconds: body.live.suggestedBreakSeconds ?? null,
          lastCompletedSessionId: body.sessions[0]?.id ?? null,
          serverTime: '2026-12-15T13:05:00.000Z',
        }),
      })
    }),
  )

  const startTime = Date.parse('2026-12-15T10:00:00.000Z')
  const sessionId = '01940000-0000-7000-8000-000000000950'
  const started = await applyOfflineCommand(
    user.id,
    idle,
    {
      commandId: '01940000-0000-7000-8000-000000000951',
      type: 'START',
      expectedVersion: 4,
      sessionId,
      phase: 'FOCUS',
      mode: 'FLOW',
    },
    startTime,
    4,
  )
  expect(started.decision).toBe('APPLIED')
  expect(started.snapshot.mode).toBe('FLOW')

  // Pause at 10:10, resume at 10:15 -> last user command is 10:15, endsAt shifts to 13:05.
  const paused = await applyOfflineCommand(
    user.id,
    started.snapshot,
    {
      commandId: '01940000-0000-7000-8000-000000000952',
      type: 'PAUSE',
      expectedVersion: started.snapshot.version,
    },
    Date.parse('2026-12-15T10:10:00.000Z'),
    4,
  )
  expect(paused.decision).toBe('APPLIED')
  const resumed = await applyOfflineCommand(
    user.id,
    paused.snapshot,
    {
      commandId: '01940000-0000-7000-8000-000000000953',
      type: 'RESUME',
      expectedVersion: paused.snapshot.version,
    },
    Date.parse('2026-12-15T10:15:00.000Z'),
    4,
  )
  expect(resumed.decision).toBe('APPLIED')

  // Reconnect at 13:05:00 -> cap reached offline, expires as AUTO_COMPLETED with attendedUntil=10:15:00Z.
  vi.setSystemTime(new Date('2026-12-15T13:05:00.000Z'))
  const flushed = await flushOfflineTimer(user.id)
  expect(flushed.status).toBe('SYNCED')
  expect(syncPayloads).toHaveLength(1)
  const uploaded = syncPayloads[0]!.sessions[0]!
  expect(uploaded.id).toBe(sessionId)
  expect(uploaded.mode).toBe('FLOW')
  expect(uploaded.outcome).toBe('AUTO_COMPLETED')
  expect(uploaded.attendedUntil).toBe('2026-12-15T10:15:00Z')
  expect(syncPayloads[0]!.live.suggestedBreakSeconds).toBe(1800)
})

test('uploads a timed session that expired offline without commands as COMPLETED, never AUTO_COMPLETED', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const idle = makeTimerSnapshot({
    version: 4,
    status: 'IDLE',
    phase: 'FOCUS',
    serverTime: '2026-12-15T10:00:00.000Z',
  })
  const syncPayloads: OfflineSyncRequest[] = []

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(idle)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(idle)),
    http.post(apiUrl('/timer/commands'), () => HttpResponse.error()),
    http.post(apiUrl('/timer/offline-sync'), async ({ request }) => {
      const body = await request.json() as OfflineSyncRequest
      syncPayloads.push(body)
      return HttpResponse.json({
        result: 'ADOPTED',
        snapshot: makeTimerSnapshot({
          version: 5,
          status: 'IDLE',
          phase: 'FOCUS',
          cycleIndex: 1,
          suggestedNextPhase: 'SHORT_BREAK',
          lastCompletedSessionId: body.sessions[0]?.id ?? null,
          serverTime: '2026-12-15T10:30:00.000Z',
        }),
      })
    }),
  )

  const sessionId = '01940000-0000-7000-8000-000000000960'
  const started = await applyOfflineCommand(
    user.id,
    idle,
    {
      commandId: '01940000-0000-7000-8000-000000000961',
      type: 'START',
      expectedVersion: 4,
      sessionId,
      phase: 'FOCUS',
      durationSeconds: 1500,
    },
    Date.parse('2026-12-15T10:00:00.000Z'),
    4,
  )
  expect(started.decision).toBe('APPLIED')

  // No command until well after the end: the local machine records a silent expiry, which the
  // server accepts as AUTO_COMPLETED only for flow sessions (a 422 would reject the whole sync).
  vi.setSystemTime(new Date('2026-12-15T10:30:00.000Z'))
  const flushed = await flushOfflineTimer(user.id)
  expect(flushed.status).toBe('SYNCED')
  const uploaded = syncPayloads[0]!.sessions[0]!
  expect(uploaded.id).toBe(sessionId)
  expect(uploaded.mode).toBe('TIMED')
  expect(uploaded.outcome).toBe('COMPLETED')
  expect(uploaded.attendedUntil).toBeNull()
})


test('keeps the attendance cutoff inside a flow continuation split on STORED_SEPARATELY', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const idle = makeTimerSnapshot({
    version: 4,
    status: 'IDLE',
    phase: 'FOCUS',
    serverTime: '2026-12-15T10:00:00.000Z',
  })
  const syncPayloads: OfflineSyncRequest[] = []
  let networkDown = true

  server.use(
    http.post(apiUrl('/timer/offline-sync'), async ({ request }) => {
      if (networkDown) return HttpResponse.error()
      syncPayloads.push(await request.json() as OfflineSyncRequest)
      return HttpResponse.json({
        result: 'STORED_SEPARATELY',
        snapshot: makeTimerSnapshot({
          version: 5,
          status: 'IDLE',
          phase: 'FOCUS',
          serverTime: '2026-12-15T14:00:00.000Z',
        }),
      })
    }),
  )

  const started = await applyOfflineCommand(
    user.id,
    idle,
    {
      commandId: '01940000-0000-7000-8000-000000000971',
      type: 'START',
      expectedVersion: 4,
      sessionId: '01940000-0000-7000-8000-000000000970',
      phase: 'FOCUS',
      mode: 'FLOW',
    },
    Date.parse('2026-12-15T10:00:00.000Z'),
    4,
  )
  expect(started.decision).toBe('APPLIED')

  // The first sync freezes the payload at 10:05 and fails on the network.
  const freeze = '2026-12-15T10:05:00Z'
  expect((await flushOfflineTimer(user.id, () => Date.parse(freeze))).status).toBe('RETRY_LATER')

  // The flow reaches its 3 h cap before the retry, with no command after the start, so the
  // stored session's attendance cutoff is the start time, before the split point.
  vi.setSystemTime(new Date('2026-12-15T14:00:00.000Z'))
  const expired = await expireOfflineTimer(user.id, Date.parse('2026-12-15T14:00:00.000Z'))
  expect(expired?.storedSession?.outcome).toBe('AUTO_COMPLETED')
  networkDown = false
  expect((await flushOfflineTimer(user.id)).status).toBe('SYNCED')
  expect((await flushOfflineTimer(user.id)).status).toBe('SYNCED')

  expect(syncPayloads).toHaveLength(2)
  const continuation = syncPayloads[1]!.sessions[0]!
  expect(continuation.startedAt).toBe(freeze)
  expect(continuation.outcome).toBe('AUTO_COMPLETED')
  expect(continuation.attendedUntil).toBe(freeze)
})
