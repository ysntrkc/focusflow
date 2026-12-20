import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { MemoryRouter } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, test, vi } from 'vitest'
import { setAccessToken } from '../api/client'
import type { ExcludeSessionRequest, TimerCommand } from '../api/timer'
import { AuthProvider } from '../auth/AuthProvider'
import { resetNativeBridgeCache, type IdleReturnedEvent } from '../native'
import { NoticeProvider } from '../shell/NoticeContext'
import {
  apiUrl,
  defaultSettings,
  makeSession,
  makeTimerSnapshot,
  tokens,
  user,
} from '../test/fixtures'
import { recordServerTimeSample, resetClockOffset } from '../timer/clock'
import { TimerProvider } from '../timer/TimerProvider'
import { IdleSheet } from './IdleSheet'
import { convertIdleEventToServerSpan } from './useIdleQueue'

const NATIVE_ORIGIN = 'https://focusflow.ysntrkc.dev'

type EventCallback = (event: { payload: unknown }) => void

const mockState = vi.hoisted(() => ({
  invoke: vi.fn<(cmd: string, args?: Record<string, unknown>) => Promise<unknown>>(),
  listeners: new Map<string, Set<EventCallback>>(),
}))

function emitTauriEvent(name: string, payload: unknown) {
  const callbacks = mockState.listeners.get(name)
  if (!callbacks) return
  for (const cb of callbacks) {
    cb({ payload })
  }
}

vi.mock('@tauri-apps/api/core', () => ({
  invoke: (cmd: string, args?: Record<string, unknown>) => mockState.invoke(cmd, args),
}))

vi.mock('@tauri-apps/api/event', () => ({
  listen: vi.fn((eventName: string, handler: EventCallback) => {
    let set = mockState.listeners.get(eventName)
    if (!set) {
      set = new Set()
      mockState.listeners.set(eventName, set)
    }
    set.add(handler)
    return Promise.resolve(() => {
      mockState.listeners.get(eventName)?.delete(handler)
    })
  }),
}))

vi.mock('@tauri-apps/api/window', () => ({
  getCurrentWindow: () => ({
    isFocused: () => Promise.resolve(true),
    onFocusChanged: () => Promise.resolve(() => undefined),
  }),
}))

vi.mock('@tauri-apps/api/app', () => ({ getVersion: () => Promise.resolve('0.2.0') }))
vi.mock('@tauri-apps/plugin-autostart', () => ({
  isEnabled: () => Promise.resolve(false),
  enable: () => Promise.resolve(),
  disable: () => Promise.resolve(),
}))
vi.mock('@tauri-apps/plugin-clipboard-manager', () => ({ writeText: () => Promise.resolve() }))
vi.mock('@tauri-apps/plugin-notification', () => ({
  isPermissionGranted: () => Promise.resolve(true),
  requestPermission: () => Promise.resolve('granted'),
  sendNotification: () => undefined,
}))
vi.mock('@tauri-apps/plugin-opener', () => ({ openUrl: () => Promise.resolve() }))
vi.mock('@tauri-apps/plugin-process', () => ({ relaunch: () => Promise.resolve() }))
vi.mock('@tauri-apps/plugin-updater', () => ({ check: () => Promise.resolve(null) }))

function nativeApiUrl(path: string) {
  return `${NATIVE_ORIGIN}/api/v1${path}`
}

const server = setupServer()

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))

beforeEach(() => {
  vi.stubEnv('VITE_NATIVE', 'tauri')
  vi.stubEnv('VITE_API_ORIGIN', NATIVE_ORIGIN)
  resetNativeBridgeCache()
  resetClockOffset()
  mockState.invoke.mockReset().mockImplementation((cmd) => {
    if (cmd === 'secret_get') return Promise.resolve('refresh-v1')
    return Promise.resolve(undefined)
  })
  mockState.listeners.clear()
})

afterEach(() => {
  setAccessToken(null)
  window.localStorage.clear()
  server.resetHandlers()
  vi.unstubAllEnvs()
  vi.restoreAllMocks()
  resetNativeBridgeCache()
  resetClockOffset()
})

afterAll(() => server.close())

function renderWithProviders() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  })
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>
        <AuthProvider>
          <NoticeProvider>
            <TimerProvider>
              <IdleSheet />
            </TimerProvider>
          </NoticeProvider>
        </AuthProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

function setupCommonHandlers(timerSnapshot = makeTimerSnapshot()) {
  server.use(
    http.post(nativeApiUrl('/auth/refresh'), () =>
      HttpResponse.json({ ...tokens, refreshToken: 'refresh-v2' }),
    ),
    http.get(nativeApiUrl('/settings'), () =>
      HttpResponse.json({ ...defaultSettings, timeZone: 'Europe/Istanbul' }),
    ),
    http.get(nativeApiUrl('/timer'), () => HttpResponse.json(timerSnapshot)),
    http.get(nativeApiUrl('/events'), () =>
      new Response('', { status: 200, headers: { 'Content-Type': 'text/event-stream' } }),
    ),
    http.get(nativeApiUrl('/sessions'), () => HttpResponse.json([])),
    http.post(nativeApiUrl('/timer/presence'), () => new HttpResponse(null, { status: 204 })),
    http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  )
}

describe('convertIdleEventToServerSpan', () => {
  test('converts epoch instants using serverNow() + (epochMs - Date.now()) preserving duration', () => {
    const localNow = Date.parse('2026-12-17T11:22:00.000Z') // 14:22 Istanbul
    const serverNowMs = Date.parse('2026-12-17T11:17:00.000Z') // 14:17 Istanbul (5 min behind local)
    vi.spyOn(Date, 'now').mockReturnValue(localNow)
    vi.spyOn(performance, 'now').mockReturnValue(10_000)
    recordServerTimeSample(new Date(serverNowMs).toISOString(), performance.timeOrigin + 10_000)

    const span = convertIdleEventToServerSpan({
      sessionId: 'sess-1',
      fromEpochMs: Date.parse('2026-12-17T11:10:00.000Z'), // 12 min before localNow
      toEpochMs: localNow,
    })

    expect(span).not.toBeNull()
    expect(span?.fromIso).toBe('2026-12-17T11:05:00.000Z') // 14:05 Istanbul
    expect(span?.toIso).toBe('2026-12-17T11:17:00.000Z') // 14:17 Istanbul
    expect(span?.minutes).toBe(12)
  })
})

describe('IdleSheet', () => {
  test('renders Turkish prompt with Say focused by default, queues spans FIFO without merging, and runs EXCLUDE on active focus', async () => {
    const now = Date.parse('2026-12-17T11:17:00.000Z') // 14:17 Europe/Istanbul
    vi.spyOn(Date, 'now').mockReturnValue(now)
    vi.spyOn(performance, 'now').mockReturnValue(1_000)

    const activeSnapshot = makeTimerSnapshot({
      version: 3,
      status: 'RUNNING',
      phase: 'FOCUS',
      sessionId: 'sess-active-1',
      segmentStartedAt: '2026-12-17T11:00:00.000Z',
      endsAt: '2026-12-17T11:25:00.000Z',
      serverTime: new Date(now).toISOString(),
    })
    const commands: TimerCommand[] = []

    setupCommonHandlers(activeSnapshot)
    server.use(
      http.post(nativeApiUrl('/timer/commands'), async ({ request }) => {
        const body = await request.json() as TimerCommand
        commands.push(body)
        return HttpResponse.json({
          ...activeSnapshot,
          version: 4,
          endsAt: '2026-12-17T11:37:00.000Z',
        })
      }),
    )

    const visitor = userEvent.setup()
    renderWithProviders()

    await waitFor(() => {
      expect(mockState.listeners.get('idle-returned')?.size).toBe(1)
    })

    // Emit two spans: oldest first must be shown, never merged.
    const firstEvent: IdleReturnedEvent = {
      sessionId: 'sess-active-1',
      fromEpochMs: Date.parse('2026-12-17T11:05:00.000Z'), // 14:05
      toEpochMs: Date.parse('2026-12-17T11:17:00.000Z'), // 14:17 (12 dk)
    }
    const secondEvent: IdleReturnedEvent = {
      sessionId: 'sess-active-1',
      fromEpochMs: Date.parse('2026-12-17T11:18:00.000Z'), // 14:18
      toEpochMs: Date.parse('2026-12-17T11:28:00.000Z'), // 14:28 (10 dk)
    }

    act(() => {
      emitTauriEvent('idle-returned', firstEvent)
      emitTauriEvent('idle-returned', secondEvent)
    })

    expect(await screen.findByText('12 dk yoktun (14:05–14:17). Bu süre sayılsın mı?')).toBeVisible()
    const sayButton = screen.getByRole('button', { name: 'Say' })
    expect(sayButton).toHaveFocus()

    await visitor.click(screen.getByRole('button', { name: 'Çıkar' }))

    await waitFor(() => {
      expect(commands).toHaveLength(1)
      expect(commands[0]?.type).toBe('EXCLUDE')
      expect(commands[0]?.sessionId).toBe('sess-active-1')
      expect(commands[0]?.from).toBe('2026-12-17T11:05:00.000Z')
      expect(commands[0]?.to).toBe('2026-12-17T11:17:00.000Z')
    })

    // Next queued span appears unmerged.
    expect(await screen.findByText('10 dk yoktun (14:18–14:28). Bu süre sayılsın mı?')).toBeVisible()
    await visitor.click(screen.getByRole('button', { name: 'Say' }))

    await waitFor(() => {
      expect(screen.queryByRole('dialog')).toBeNull()
    })
    expect(commands).toHaveLength(1)
  })

  test('disables Çıkar with offline reason when offline and re-enables once online', async () => {
    const onLineSpy = vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const now = Date.parse('2026-12-17T11:17:00.000Z')
    vi.spyOn(Date, 'now').mockReturnValue(now)

    const activeSnapshot = makeTimerSnapshot({
      version: 2,
      status: 'RUNNING',
      phase: 'FOCUS',
      sessionId: 'sess-offline-1',
      endsAt: '2026-12-17T11:30:00.000Z',
      serverTime: new Date(now).toISOString(),
    })

    setupCommonHandlers(activeSnapshot)
    renderWithProviders()

    await waitFor(() => {
      expect(mockState.listeners.get('idle-returned')?.size).toBe(1)
    })

    act(() => {
      emitTauriEvent('idle-returned', {
        sessionId: 'sess-offline-1',
        fromEpochMs: Date.parse('2026-12-17T11:05:00.000Z'),
        toEpochMs: now,
      })
    })

    expect(await screen.findByText('Bağlantı gelince çıkarabilirsin')).toBeVisible()
    expect(screen.getByRole('button', { name: 'Çıkar' })).toBeDisabled()

    onLineSpy.mockReturnValue(true)
    act(() => {
      window.dispatchEvent(new Event('online'))
    })

    await waitFor(() => {
      expect(screen.getByRole('button', { name: 'Çıkar' })).toBeEnabled()
      expect(screen.queryByText('Bağlantı gelince çıkarabilirsin')).toBeNull()
    })
  })

  test('uses GET /sessions/{id} and POST /sessions/{id}/exclude when ended session is counted LIVE', async () => {
    const now = Date.parse('2026-12-17T11:30:00.000Z')
    vi.spyOn(Date, 'now').mockReturnValue(now)
    vi.spyOn(performance, 'now').mockReturnValue(1_000)

    setupCommonHandlers(makeTimerSnapshot({ status: 'IDLE', serverTime: new Date(now).toISOString() }))
    let excludedVersion: string | null = null
    let excludedBody: ExcludeSessionRequest | null = null

    server.use(
      http.get(nativeApiUrl('/sessions/sess-ended-live'), () =>
        HttpResponse.json(
          makeSession({
            id: 'sess-ended-live',
            source: 'LIVE',
            overlaps: false,
            version: 7,
          }),
        ),
      ),
      http.post(nativeApiUrl('/sessions/sess-ended-live/exclude'), async ({ request }) => {
        excludedVersion = request.headers.get('If-Match')
        excludedBody = await request.json() as ExcludeSessionRequest
        return new HttpResponse(null, { status: 204 })
      }),
    )

    const visitor = userEvent.setup()
    renderWithProviders()

    await waitFor(() => {
      expect(mockState.listeners.get('idle-returned')?.size).toBe(1)
    })

    act(() => {
      emitTauriEvent('idle-returned', {
        sessionId: 'sess-ended-live',
        fromEpochMs: Date.parse('2026-12-17T11:05:00.000Z'),
        toEpochMs: Date.parse('2026-12-17T11:17:00.000Z'),
      })
    })

    await visitor.click(await screen.findByRole('button', { name: 'Çıkar' }))

    await waitFor(() => {
      expect(excludedVersion).toBe('7')
      expect(excludedBody).toEqual({
        from: '2026-12-17T11:05:00.000Z',
        to: '2026-12-17T11:17:00.000Z',
      })
      expect(screen.queryByRole('dialog')).toBeNull()
    })
  })

  test('shows History fallback with Tamam for non-LIVE, flagged, or missing sessions', async () => {
    const now = Date.parse('2026-12-17T11:30:00.000Z')
    vi.spyOn(Date, 'now').mockReturnValue(now)

    setupCommonHandlers(makeTimerSnapshot({ status: 'IDLE', serverTime: new Date(now).toISOString() }))
    server.use(
      http.get(nativeApiUrl('/sessions/sess-offline-src'), () =>
        HttpResponse.json(makeSession({ id: 'sess-offline-src', source: 'OFFLINE', overlaps: false })),
      ),
      http.get(nativeApiUrl('/sessions/sess-flagged'), () =>
        HttpResponse.json(makeSession({ id: 'sess-flagged', source: 'LIVE', overlaps: true })),
      ),
      http.get(nativeApiUrl('/sessions/sess-missing'), () =>
        new HttpResponse(null, { status: 404 }),
      ),
    )

    const visitor = userEvent.setup()
    renderWithProviders()

    await waitFor(() => {
      expect(mockState.listeners.get('idle-returned')?.size).toBe(1)
    })

    for (const sessionId of ['sess-offline-src', 'sess-flagged', 'sess-missing']) {
      act(() => {
        emitTauriEvent('idle-returned', {
          sessionId,
          fromEpochMs: Date.parse('2026-12-17T11:05:00.000Z'),
          toEpochMs: Date.parse('2026-12-17T11:17:00.000Z'),
        })
      })

      await visitor.click(await screen.findByRole('button', { name: 'Çıkar' }))
      expect(await screen.findByText("Bu oturumu Geçmiş'ten düzeltebilirsin")).toBeVisible()
      await visitor.click(screen.getByRole('button', { name: 'Tamam' }))
      await waitFor(() => {
        expect(screen.queryByRole('dialog')).toBeNull()
      })
    }

    expect(user.id).toBe('user-1')
  })

  test('falls through to GET /sessions/{id} when active EXCLUDE gets 409 completed snapshot', async () => {
    const now = Date.parse('2026-12-17T11:17:00.000Z')
    vi.spyOn(Date, 'now').mockReturnValue(now)
    vi.spyOn(performance, 'now').mockReturnValue(1_000)

    const activeSnapshot = makeTimerSnapshot({
      version: 3,
      status: 'RUNNING',
      phase: 'FOCUS',
      sessionId: 'sess-just-ended',
      endsAt: '2026-12-17T11:25:00.000Z',
      serverTime: new Date(now).toISOString(),
    })
    const completedSnapshot = makeTimerSnapshot({
      version: 4,
      status: 'IDLE',
      phase: 'FOCUS',
      lastCompletedSessionId: 'sess-just-ended',
      serverTime: new Date(now).toISOString(),
    })

    let excludedViaSession = false
    setupCommonHandlers(activeSnapshot)
    server.use(
      http.post(nativeApiUrl('/timer/commands'), () =>
        HttpResponse.json(
          { title: 'Conflict', status: 409, snapshot: completedSnapshot },
          { status: 409, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
      http.get(nativeApiUrl('/sessions/sess-just-ended'), () =>
        HttpResponse.json(makeSession({ id: 'sess-just-ended', source: 'LIVE', overlaps: false, version: 2 })),
      ),
      http.post(nativeApiUrl('/sessions/sess-just-ended/exclude'), () => {
        excludedViaSession = true
        return new HttpResponse(null, { status: 204 })
      }),
    )

    const visitor = userEvent.setup()
    renderWithProviders()

    await waitFor(() => {
      expect(mockState.listeners.get('idle-returned')?.size).toBe(1)
    })

    act(() => {
      emitTauriEvent('idle-returned', {
        sessionId: 'sess-just-ended',
        fromEpochMs: Date.parse('2026-12-17T11:05:00.000Z'),
        toEpochMs: now,
      })
    })

    await visitor.click(await screen.findByRole('button', { name: 'Çıkar' }))

    await waitFor(() => {
      expect(excludedViaSession).toBe(true)
      expect(screen.queryByRole('dialog', { name: 'Boşta geçen süre' })).toBeNull()
    })
  })
})
