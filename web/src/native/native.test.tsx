import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, test, vi } from 'vitest'
import { apiRequest, refreshSession, setAccessToken } from '../api/client'
import { getMcpUrl } from '../assistants/ConnectGuide'
import { readCachedUser, writeCachedUser } from '../auth/AuthProvider'
import { defaultSettings, makeTask, makeTimerSnapshot, tokens, user } from '../test/fixtures'
import { renderApp } from '../test/renderApp'
import { writeCachedTimerSnapshot } from '../timer/offline'
import {
  checkForUpdate,
  downloadAndInstallUpdate,
  getAppVersion,
  getShortcuts,
  idleConfig,
  idleReset,
  isAutostartEnabled,
  onIdleReturned,
  onWindowFocus,
  onWindowFullscreenChange,
  relaunch,
  resetNativeBridgeCache,
  setAutostart,
  setShortcuts,
  setWindowFullscreen,
  toggleMini,
  type IdleReturnedEvent,
  type UpdateDownloadProgress,
} from './index'
import { resetShortcutErrorMonitor } from './shortcutError'

const NATIVE_ORIGIN = 'https://focusflow.ysntrkc.dev'

type EventCallback = (event: { payload: unknown }) => void

const mockState = vi.hoisted(() => ({
  invoke: vi.fn<(cmd: string, args?: Record<string, unknown>) => Promise<unknown>>(),
  listeners: new Map<string, Set<EventCallback>>(),
  windowFocused: true,
  focusListeners: new Set<(event: { payload: boolean }) => void>(),
  onFocusChangedThrow: null as Error | null,
  windowFullscreen: false,
  setFullscreen: vi.fn<(fullscreen: boolean) => Promise<void>>(),
  resizeListeners: new Set<() => void>(),
  openUrl: vi.fn<(url: string) => Promise<void>>(),
  writeText: vi.fn<(text: string) => Promise<void>>(),
  isPermissionGranted: vi.fn<() => Promise<boolean>>(),
  requestPermission: vi.fn<() => Promise<string>>(),
  sendNotification: vi.fn<(opts: { title: string; body?: string }) => void>(),
  getVersion: vi.fn<() => Promise<string>>(),
  autostartEnabled: vi.fn<() => Promise<boolean>>(),
  autostartEnable: vi.fn<() => Promise<void>>(),
  autostartDisable: vi.fn<() => Promise<void>>(),
  updaterCheck: vi.fn<() => Promise<unknown>>(),
  relaunch: vi.fn<() => Promise<void>>(),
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
    isFocused: () => Promise.resolve(mockState.windowFocused),
    isFullscreen: () => Promise.resolve(mockState.windowFullscreen),
    setFullscreen: (fullscreen: boolean) => mockState.setFullscreen(fullscreen),
    onResized: (handler: () => void) => {
      mockState.resizeListeners.add(handler)
      return Promise.resolve(() => {
        mockState.resizeListeners.delete(handler)
      })
    },
    onFocusChanged: (handler: (event: { payload: boolean }) => void) => {
      if (mockState.onFocusChangedThrow) {
        throw mockState.onFocusChangedThrow
      }
      mockState.focusListeners.add(handler)
      return Promise.resolve(() => {
        mockState.focusListeners.delete(handler)
      })
    },
  }),
}))

vi.mock('@tauri-apps/plugin-opener', () => ({
  openUrl: (url: string) => mockState.openUrl(url),
}))

vi.mock('@tauri-apps/plugin-clipboard-manager', () => ({
  writeText: (text: string) => mockState.writeText(text),
}))

vi.mock('@tauri-apps/plugin-notification', () => ({
  isPermissionGranted: () => mockState.isPermissionGranted(),
  requestPermission: () => mockState.requestPermission(),
  sendNotification: (opts: { title: string; body?: string }) => mockState.sendNotification(opts),
}))

vi.mock('@tauri-apps/api/app', () => ({
  getVersion: () => mockState.getVersion(),
}))

vi.mock('@tauri-apps/plugin-autostart', () => ({
  isEnabled: () => mockState.autostartEnabled(),
  enable: () => mockState.autostartEnable(),
  disable: () => mockState.autostartDisable(),
}))

vi.mock('@tauri-apps/plugin-updater', () => ({
  check: () => mockState.updaterCheck(),
}))

vi.mock('@tauri-apps/plugin-process', () => ({
  relaunch: () => mockState.relaunch(),
}))

const server = setupServer()
let disposeApp: (() => void) | undefined

function nativeApiUrl(path: string) {
  return `${NATIVE_ORIGIN}/api/v1${path}`
}

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))

beforeEach(() => {
  vi.stubEnv('VITE_NATIVE', 'tauri')
  vi.stubEnv('VITE_API_ORIGIN', NATIVE_ORIGIN)
  resetNativeBridgeCache()
  resetShortcutErrorMonitor()
  mockState.invoke.mockReset()
  mockState.listeners.clear()
  mockState.focusListeners.clear()
  mockState.onFocusChangedThrow = null
  mockState.windowFocused = true
  mockState.windowFullscreen = false
  mockState.setFullscreen.mockReset().mockResolvedValue(undefined)
  mockState.resizeListeners.clear()
  mockState.openUrl.mockReset().mockResolvedValue(undefined)
  mockState.writeText.mockReset().mockResolvedValue(undefined)
  mockState.isPermissionGranted.mockReset().mockResolvedValue(true)
  mockState.requestPermission.mockReset().mockResolvedValue('granted')
  mockState.sendNotification.mockReset()
  mockState.getVersion.mockReset().mockResolvedValue('0.2.0')
  mockState.autostartEnabled.mockReset().mockResolvedValue(false)
  mockState.autostartEnable.mockReset().mockResolvedValue(undefined)
  mockState.autostartDisable.mockReset().mockResolvedValue(undefined)
  mockState.updaterCheck.mockReset().mockResolvedValue(null)
  mockState.relaunch.mockReset().mockResolvedValue(undefined)
})

afterEach(() => {
  disposeApp?.()
  disposeApp = undefined
  setAccessToken(null)
  window.localStorage.clear()
  server.resetHandlers()
  vi.unstubAllEnvs()
  resetNativeBridgeCache()
  resetShortcutErrorMonitor()
})

afterAll(() => server.close())

describe('native Tauri mode', () => {
  test('uses VITE_API_ORIGIN with credentials omit and computes native MCP URL', async () => {
    let seenUrl = ''
    const fetchSpy = vi.spyOn(globalThis, 'fetch')

    server.use(
      http.get(nativeApiUrl('/settings'), ({ request }) => {
        seenUrl = request.url
        return HttpResponse.json(defaultSettings)
      }),
    )

    setAccessToken('access-1', 900, user.id)
    const settings = await apiRequest<typeof defaultSettings>('/settings')

    expect(settings.focusMinutes).toBe(defaultSettings.focusMinutes)
    expect(seenUrl).toBe(`${NATIVE_ORIGIN}/api/v1/settings`)
    const fetchInit = fetchSpy.mock.calls[0]?.[1]
    expect(fetchInit?.credentials).toBe('omit')
    expect(getMcpUrl()).toBe(`${NATIVE_ORIGIN}/mcp`)
    fetchSpy.mockRestore()
  })

  test('does not call /auth/refresh at launch when no stored secret exists', async () => {
    const refreshSpy = vi.fn()
    mockState.invoke.mockImplementation((cmd) => {
      if (cmd === 'secret_get') return Promise.resolve(null)
      return Promise.resolve(null)
    })

    server.use(
      http.post(nativeApiUrl('/auth/refresh'), () => {
        refreshSpy()
        return HttpResponse.json(tokens)
      }),
    )

    disposeApp = renderApp('/focus')

    expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeVisible()
    expect(refreshSpy).not.toHaveBeenCalled()
    expect(mockState.invoke).toHaveBeenCalledWith('secret_get', undefined)
    expect(mockState.invoke).not.toHaveBeenCalledWith('secret_delete', undefined)
  })

  test('saves refresh token on sign-in, rotates on refresh, and deletes on sign-out', async () => {
    let storedSecret: string | null = null
    const seenHeaders: Record<string, string | null> = {}
    let seenRefreshBody: unknown
    let seenLogoutBody: unknown

    mockState.invoke.mockImplementation((cmd, args) => {
      if (cmd === 'secret_get') return Promise.resolve(storedSecret)
      if (cmd === 'secret_set') {
        storedSecret = typeof args?.token === 'string' ? args.token : ''
        return Promise.resolve(undefined)
      }
      if (cmd === 'secret_delete') {
        storedSecret = null
        return Promise.resolve(undefined)
      }
      return Promise.resolve(null)
    })

    server.use(
      http.post(nativeApiUrl('/auth/login'), ({ request }) => {
        seenHeaders.login = request.headers.get('X-Refresh-Transport')
        return HttpResponse.json({
          ...tokens,
          accessToken: 'access-initial',
          refreshToken: 'refresh-v1',
        })
      }),
      http.post(nativeApiUrl('/auth/refresh'), async ({ request }) => {
        seenHeaders.refresh = request.headers.get('X-Refresh-Transport')
        seenRefreshBody = await request.json()
        return HttpResponse.json({
          ...tokens,
          accessToken: 'access-rotated',
          refreshToken: 'refresh-v2',
        })
      }),
      http.post(nativeApiUrl('/auth/logout'), async ({ request }) => {
        seenHeaders.logout = request.headers.get('X-Refresh-Transport')
        seenLogoutBody = await request.json()
        return new HttpResponse(null, { status: 204 })
      }),
      http.get(nativeApiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
      http.get(nativeApiUrl('/tags'), () => HttpResponse.json([])),
      http.get(nativeApiUrl('/tasks'), () => HttpResponse.json([])),
      http.get(nativeApiUrl('/day-plans/:date'), ({ params }) =>
        HttpResponse.json({ date: String(params.date), taskIds: [] }),
      ),
      http.get(nativeApiUrl('/sessions'), () => HttpResponse.json([])),
      http.get(nativeApiUrl('/weeks/:weekStart'), () =>
        HttpResponse.json({
          weekStart: '2026-12-14',
          focusedSeconds: 0,
          goalSeconds: 36000,
          days: [],
          byProject: [],
          byTag: [],
          tasksDone: [],
          waitingOn: [],
          resumeNotes: [],
          markdown: '',
        }),
      ),
      http.get(nativeApiUrl('/timer'), () => HttpResponse.json(makeTimerSnapshot())),
      http.get(nativeApiUrl('/events'), () =>
        new Response('', { status: 200, headers: { 'Content-Type': 'text/event-stream' } }),
      ),
    )

    const visitor = userEvent.setup()
    disposeApp = renderApp('/login')

    await visitor.type(await screen.findByLabelText('E-posta'), user.email)
    await visitor.type(screen.getByLabelText('Parola'), 'secret-password')
    await visitor.click(screen.getByRole('button', { name: 'Giriş yap' }))

    await waitFor(() => {
      expect(storedSecret).toBe('refresh-v1')
    })
    expect(seenHeaders.login).toBe('body')

    // Trigger refresh rotation explicitly.
    const rotated = await refreshSession()
    expect(rotated.accessToken).toBe('access-rotated')
    expect(seenHeaders.refresh).toBe('body')
    expect(seenRefreshBody).toEqual({ refreshToken: 'refresh-v1' })
    expect(storedSecret).toBe('refresh-v2')

    // Sign out from Settings and verify body + secret_delete.
    await visitor.click(await screen.findByRole('link', { name: 'Ayarlar' }))
    await visitor.click(await screen.findByRole('link', { name: 'Hesap' }))
    await visitor.click(await screen.findByRole('button', { name: 'Çıkış yap' }))

    expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeVisible()
    expect(seenHeaders.logout).toBe('body')
    expect(seenLogoutBody).toEqual({ refreshToken: 'refresh-v2' })
    expect(storedSecret).toBeNull()
    expect(mockState.invoke).toHaveBeenCalledWith('secret_delete', undefined)
    expect(mockState.invoke).toHaveBeenCalledWith('idle_reset', undefined)
  })

  test('signs out cleanly when secret_set fails after refresh rotation', async () => {
    let secretDeleted = false
    let revokedBody: unknown

    mockState.invoke.mockImplementation((cmd) => {
      if (cmd === 'secret_get') return Promise.resolve('refresh-v1')
      if (cmd === 'secret_set') return Promise.reject(new Error('Keychain locked'))
      if (cmd === 'secret_delete') {
        secretDeleted = true
        return Promise.resolve(undefined)
      }
      return Promise.resolve(null)
    })

    server.use(
      http.post(nativeApiUrl('/auth/refresh'), () =>
        HttpResponse.json({
          ...tokens,
          accessToken: 'access-rotated',
          refreshToken: 'refresh-v2',
        }),
      ),
      http.post(nativeApiUrl('/auth/logout'), async ({ request }) => {
        revokedBody = await request.json()
        return new HttpResponse(null, { status: 204 })
      }),
    )

    disposeApp = renderApp('/focus')

    expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeVisible()
    expect(secretDeleted).toBe(true)
    expect(revokedBody).toEqual({ refreshToken: 'refresh-v2' })
  })

  test('sends tray_state on timer state changes and maps tray actions to timer commands', async () => {
    const baseNow = Date.now()
    const task = makeTask({ id: 'task-1', title: 'Deney raporu' })
    const initialIdle = makeTimerSnapshot({
      version: 1,
      status: 'IDLE',
      phase: 'FOCUS',
      serverTime: new Date(baseNow).toISOString(),
    })
    const runningSnapshot = makeTimerSnapshot({
      version: 2,
      status: 'RUNNING',
      phase: 'FOCUS',
      sessionId: 'sess-1',
      taskId: task.id,
      segmentStartedAt: new Date(baseNow).toISOString(),
      endsAt: new Date(baseNow + 25 * 60_000).toISOString(),
      serverTime: new Date(baseNow).toISOString(),
    })
    const pausedSnapshot = makeTimerSnapshot({
      version: 3,
      status: 'PAUSED',
      phase: 'FOCUS',
      sessionId: 'sess-1',
      taskId: task.id,
      pausedRemainingMillis: 900_000,
      pausedRemainingSeconds: 900,
      serverTime: new Date(baseNow + 10 * 60_000).toISOString(),
    })

    const sentCommands: Array<Record<string, unknown>> = []
    const trayStates: Array<Record<string, unknown>> = []

    mockState.invoke.mockImplementation((cmd, args) => {
      if (cmd === 'secret_get') return Promise.resolve('refresh-v1')
      if (cmd === 'secret_set') return Promise.resolve(undefined)
      if (cmd === 'tray_state' && args?.state) {
        trayStates.push(args.state as Record<string, unknown>)
        return Promise.resolve(undefined)
      }
      return Promise.resolve(null)
    })

    server.use(
      http.post(nativeApiUrl('/auth/refresh'), () =>
        HttpResponse.json({ ...tokens, refreshToken: 'refresh-v2' }),
      ),
      http.get(nativeApiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
      http.get(nativeApiUrl('/tasks'), () => HttpResponse.json([task])),
      http.get(nativeApiUrl('/timer'), () => HttpResponse.json(initialIdle)),
      http.get(nativeApiUrl('/events'), () =>
        new Response('', { status: 200, headers: { 'Content-Type': 'text/event-stream' } }),
      ),
      http.post(nativeApiUrl('/timer/commands'), async ({ request }) => {
        const body = await request.json() as Record<string, unknown>
        sentCommands.push(body)
        if (body.type === 'START') return HttpResponse.json(runningSnapshot)
        if (body.type === 'PAUSE') return HttpResponse.json(pausedSnapshot)
        return HttpResponse.json(runningSnapshot)
      }),
    )

    disposeApp = renderApp('/focus')
    expect(await screen.findByRole('heading', { name: 'Odak' })).toBeVisible()

    // Wait for initial tray_state and tray-action listener registration.
    await waitFor(() => {
      expect(trayStates.some((state) => state.status === 'IDLE')).toBe(true)
      expect(mockState.listeners.get('tray-action')?.size).toBeGreaterThan(0)
    })

    // Emit tray-action start-focus -> START command -> RUNNING tray_state with taskTitle.
    emitTauriEvent('tray-action', 'start-focus')
    await waitFor(() => {
      expect(sentCommands[0]?.type).toBe('START')
      expect(sentCommands[0]?.phase).toBe('FOCUS')
      expect(sentCommands[0]?.durationSeconds).toBe(defaultSettings.focusMinutes * 60)
      expect(trayStates.some((state) =>
        state.status === 'RUNNING'
        && state.phase === 'FOCUS'
        && state.sessionId === 'sess-1'
        && typeof state.endsAtEpochMs === 'number'
        && typeof state.segmentStartedAtEpochMs === 'number'
        && state.taskTitle === 'Deney raporu',
      )).toBe(true)
    })

    // Emit tray-action pause -> PAUSE command -> PAUSED tray_state with pausedRemainingMs.
    emitTauriEvent('tray-action', 'pause')
    await waitFor(() => {
      expect(sentCommands[1]?.type).toBe('PAUSE')
      expect(trayStates.some((state) =>
        state.status === 'PAUSED'
        && state.sessionId === 'sess-1'
        && state.pausedRemainingMs === 900_000
        && state.taskTitle === 'Deney raporu',
      )).toBe(true)
    })
  })

  test('opens quick capture on shortcut capture event and shows shortcut-error once in Settings', async () => {
    mockState.invoke.mockImplementation((cmd) => {
      if (cmd === 'secret_get') return Promise.resolve('refresh-v1')
      if (cmd === 'secret_set') return Promise.resolve(undefined)
      if (cmd === 'shortcut_error_get') return Promise.resolve('CmdOrCtrl+Alt+Shift+F çakışıyor')
      if (cmd === 'shortcuts_get') {
        return Promise.resolve({
          toggle: 'CommandOrControl+Alt+Shift+F',
          capture: 'CommandOrControl+Alt+Shift+N',
        })
      }
      return Promise.resolve(null)
    })

    server.use(
      http.post(nativeApiUrl('/auth/refresh'), () =>
        HttpResponse.json({ ...tokens, refreshToken: 'refresh-v2' }),
      ),
      http.get(nativeApiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
      http.get(nativeApiUrl('/tags'), () => HttpResponse.json([])),
      http.get(nativeApiUrl('/tasks'), () => HttpResponse.json([])),
      http.get(nativeApiUrl('/timer'), () => HttpResponse.json(makeTimerSnapshot())),
      http.get(nativeApiUrl('/events'), () =>
        new Response('', { status: 200, headers: { 'Content-Type': 'text/event-stream' } }),
      ),
    )

    disposeApp = renderApp('/settings/desktop')
    expect(await screen.findByText(/Genel kısayollar kaydedilemedi/i)).toBeVisible()

    await waitFor(() => {
      expect(mockState.listeners.get('shortcut')?.size).toBeGreaterThan(0)
    })
    emitTauriEvent('shortcut', 'capture')
    expect(await screen.findByLabelText('Görev başlığı')).toBeVisible()
  })

  test('serializes concurrent refreshes in-process when navigator.locks is unavailable', async () => {
    const originalLocks = navigator.locks
    Object.defineProperty(navigator, 'locks', { value: undefined, configurable: true })

    let storedSecret = 'refresh-1'
    let refreshCalls = 0

    mockState.invoke.mockImplementation((cmd, args) => {
      if (cmd === 'secret_get') return Promise.resolve(storedSecret)
      if (cmd === 'secret_set') {
        storedSecret = typeof args?.token === 'string' ? args.token : ''
        return Promise.resolve(undefined)
      }
      return Promise.resolve(null)
    })

    server.use(
      http.post(nativeApiUrl('/auth/refresh'), async () => {
        refreshCalls += 1
        await new Promise((resolve) => setTimeout(resolve, 15))
        return HttpResponse.json({
          ...tokens,
          accessToken: `access-${refreshCalls}`,
          refreshToken: `refresh-${refreshCalls + 1}`,
        })
      }),
    )

    try {
      const [first, second] = await Promise.all([refreshSession(), refreshSession()])
      expect(refreshCalls).toBe(1)
      expect(first.accessToken).toBe('access-1')
      expect(second.accessToken).toBe('access-1')
      expect(storedSecret).toBe('refresh-2')
    } finally {
      Object.defineProperty(navigator, 'locks', { value: originalLocks, configurable: true })
    }
  })

  test('keeps stored secret and cached offline session on 503 and 429 refresh errors, deletes secret on 401', async () => {
    for (const status of [503, 429] as const) {
      let storedSecret: string | null = 'refresh-v1'
      writeCachedUser(user)
      writeCachedTimerSnapshot(user.id, makeTimerSnapshot({ version: 2, status: 'IDLE' }))

      mockState.invoke.mockImplementation((cmd) => {
        if (cmd === 'secret_get') return Promise.resolve(storedSecret)
        if (cmd === 'secret_delete') {
          storedSecret = null
          return Promise.resolve(undefined)
        }
        return Promise.resolve(null)
      })

      server.use(
        http.post(nativeApiUrl('/auth/refresh'), () =>
          HttpResponse.json({ detail: 'Transient error' }, { status }),
        ),
        http.get(nativeApiUrl('/settings'), () => HttpResponse.error()),
        http.get(nativeApiUrl('/tasks'), () => HttpResponse.error()),
        http.get(nativeApiUrl('/timer'), () => HttpResponse.error()),
        http.get(nativeApiUrl('/events'), () => HttpResponse.error()),
        http.get(nativeApiUrl('/sessions'), () => HttpResponse.error()),
      )

      disposeApp = renderApp('/focus')
      expect(await screen.findByRole('heading', { name: 'Odak' })).toBeVisible()
      expect(storedSecret).toBe('refresh-v1')
      expect(readCachedUser()).toEqual(user)
      expect(mockState.invoke).not.toHaveBeenCalledWith('secret_delete', undefined)

      disposeApp()
      disposeApp = undefined
      setAccessToken(null)
      server.resetHandlers()
      mockState.invoke.mockReset()
      window.localStorage.clear()
    }

    // 401 auth rejection deletes the stored secret and signs out.
    let storedSecret: string | null = 'refresh-v1'
    writeCachedUser(user)
    mockState.invoke.mockImplementation((cmd) => {
      if (cmd === 'secret_get') return Promise.resolve(storedSecret)
      if (cmd === 'secret_delete') {
        storedSecret = null
        return Promise.resolve(undefined)
      }
      return Promise.resolve(null)
    })

    server.use(
      http.post(nativeApiUrl('/auth/refresh'), () =>
        HttpResponse.json({ detail: 'Unauthorized' }, { status: 401 }),
      ),
    )

    disposeApp = renderApp('/focus')
    expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeVisible()
    expect(storedSecret).toBeNull()
    expect(readCachedUser()).toBeNull()
    expect(mockState.invoke).toHaveBeenCalledWith('secret_delete', undefined)
  })

  test('dedupes completion notification by sessionId when Rust already notified on timer-ended', async () => {
    mockState.windowFocused = false
    let timerFetches = 0
    let completedOnServer = false
    const initialRunning = makeTimerSnapshot({
      version: 2,
      status: 'RUNNING',
      phase: 'FOCUS',
      sessionId: 'sess-done-1',
      endsAt: new Date(Date.now() + 60_000).toISOString(),
    })
    const completedSnapshot = makeTimerSnapshot({
      version: 3,
      status: 'IDLE',
      phase: 'FOCUS',
      lastCompletedSessionId: 'sess-done-1',
    })

    mockState.invoke.mockImplementation((cmd) => {
      if (cmd === 'secret_get') return Promise.resolve('refresh-v1')
      if (cmd === 'secret_set') return Promise.resolve(undefined)
      return Promise.resolve(null)
    })

    server.use(
      http.post(nativeApiUrl('/auth/refresh'), () =>
        HttpResponse.json({ ...tokens, refreshToken: 'refresh-v2' }),
      ),
      http.get(nativeApiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
      http.get(nativeApiUrl('/tags'), () => HttpResponse.json([])),
      http.get(nativeApiUrl('/tasks'), () => HttpResponse.json([])),
      http.get(nativeApiUrl('/sessions'), () => HttpResponse.json([])),
      http.get(nativeApiUrl('/timer'), () => {
        timerFetches += 1
        return HttpResponse.json(completedOnServer ? completedSnapshot : initialRunning)
      }),
      http.get(nativeApiUrl('/events'), () =>
        new Response('', { status: 200, headers: { 'Content-Type': 'text/event-stream' } }),
      ),
    )

    disposeApp = renderApp('/focus')
    expect(await screen.findByRole('heading', { name: 'Odak' })).toBeVisible()

    await waitFor(() => {
      expect(timerFetches).toBeGreaterThanOrEqual(1)
      expect(mockState.listeners.get('timer-ended')?.size).toBeGreaterThan(0)
    })

    const fetchesBeforeEvent = timerFetches
    completedOnServer = true
    emitTauriEvent('timer-ended', {
      notified: true,
      sessionId: 'sess-done-1',
      endsAtEpochMs: Date.now() - 30_000,
    })

    await waitFor(() => {
      expect(timerFetches).toBeGreaterThan(fetchesBeforeEvent)
    })

    // Give any async isWindowFocused() chain a chance to settle.
    await new Promise((resolve) => setTimeout(resolve, 20))
    expect(mockState.sendNotification).not.toHaveBeenCalled()
  })

  test('runs expiry path before mapping start-focus and toggle shortcut on an expired RUNNING snapshot', async () => {
    const originalVisibility = Object.getOwnPropertyDescriptor(document, 'visibilityState')
    Object.defineProperty(document, 'visibilityState', { value: 'hidden', configurable: true })

    try {
      for (const trigger of ['tray-start-focus', 'shortcut-toggle'] as const) {
        const baseNow = Date.now()
        const dateNowSpy = vi.spyOn(Date, 'now').mockReturnValue(baseNow)
        const perfNowSpy = vi.spyOn(performance, 'now').mockReturnValue(1_000)

        let timerFetches = 0
        let expiredOnServer = false
        const sentCommands: Array<Record<string, unknown>> = []
        const runningSnapshot = makeTimerSnapshot({
          version: 2,
          status: 'RUNNING',
          phase: 'FOCUS',
          sessionId: 'sess-expiring',
          endsAt: new Date(baseNow + 5_000).toISOString(),
          serverTime: new Date(baseNow).toISOString(),
        })
        const expiredIdleSnapshot = makeTimerSnapshot({
          version: 3,
          status: 'IDLE',
          phase: 'FOCUS',
          lastCompletedSessionId: 'sess-expiring',
          serverTime: new Date(baseNow + 10_000).toISOString(),
        })
        const restartedSnapshot = makeTimerSnapshot({
          version: 4,
          status: 'RUNNING',
          phase: 'FOCUS',
          sessionId: 'sess-restarted',
          endsAt: new Date(baseNow + 10_000 + 25 * 60_000).toISOString(),
          serverTime: new Date(baseNow + 10_000).toISOString(),
        })

        mockState.invoke.mockImplementation((cmd) => {
          if (cmd === 'secret_get') return Promise.resolve('refresh-v1')
          if (cmd === 'secret_set') return Promise.resolve(undefined)
          return Promise.resolve(null)
        })

        server.use(
          http.post(nativeApiUrl('/auth/refresh'), () =>
            HttpResponse.json({ ...tokens, refreshToken: 'refresh-v2' }),
          ),
          http.get(nativeApiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
          http.get(nativeApiUrl('/tasks'), () => HttpResponse.json([])),
          http.get(nativeApiUrl('/sessions'), () => HttpResponse.json([])),
          http.get(nativeApiUrl('/timer'), () => {
            timerFetches += 1
            return HttpResponse.json(expiredOnServer ? expiredIdleSnapshot : runningSnapshot)
          }),
          http.get(nativeApiUrl('/events'), () =>
            new Response('', { status: 200, headers: { 'Content-Type': 'text/event-stream' } }),
          ),
          http.post(nativeApiUrl('/timer/commands'), async ({ request }) => {
            const body = await request.json() as Record<string, unknown>
            sentCommands.push(body)
            return HttpResponse.json(restartedSnapshot)
          }),
        )

        disposeApp = renderApp('/focus')
        expect(await screen.findByRole('heading', { name: 'Odak' })).toBeVisible()

        await waitFor(() => {
          expect(mockState.listeners.get('tray-action')?.size).toBeGreaterThan(0)
          expect(mockState.listeners.get('shortcut')?.size).toBeGreaterThan(0)
          expect(timerFetches).toBeGreaterThanOrEqual(1)
        })

        // Advance clock past endsAt while the window is hidden so the cached snapshot is expired.
        const fetchesBeforeAction = timerFetches
        expiredOnServer = true
        dateNowSpy.mockReturnValue(baseNow + 10_000)
        perfNowSpy.mockReturnValue(11_000)

        if (trigger === 'tray-start-focus') {
          emitTauriEvent('tray-action', 'start-focus')
        } else {
          emitTauriEvent('shortcut', 'toggle')
        }

        await waitFor(() => {
          expect(timerFetches).toBeGreaterThan(fetchesBeforeAction)
          expect(sentCommands).toHaveLength(1)
        })

        expect(sentCommands[0]?.type).toBe('START')
        expect(sentCommands[0]?.phase).toBe('FOCUS')
        expect(sentCommands[0]?.expectedVersion).toBe(3)
        expect(sentCommands.some((cmd) => cmd.type === 'PAUSE')).toBe(false)

        dateNowSpy.mockRestore()
        perfNowSpy.mockRestore()
        disposeApp()
        disposeApp = undefined
        setAccessToken(null)
        server.resetHandlers()
        mockState.invoke.mockReset()
        window.localStorage.clear()
      }
    } finally {
      if (originalVisibility) {
        Object.defineProperty(document, 'visibilityState', originalVisibility)
      }
    }
  })

  test('triggers timer reconnect refetch on system-wake event', async () => {
    let timerFetches = 0
    mockState.invoke.mockImplementation((cmd) => {
      if (cmd === 'secret_get') return Promise.resolve('refresh-v1')
      if (cmd === 'secret_set') return Promise.resolve(undefined)
      return Promise.resolve(null)
    })

    server.use(
      http.post(nativeApiUrl('/auth/refresh'), () =>
        HttpResponse.json({ ...tokens, refreshToken: 'refresh-v2' }),
      ),
      http.get(nativeApiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
      http.get(nativeApiUrl('/tags'), () => HttpResponse.json([])),
      http.get(nativeApiUrl('/tasks'), () => HttpResponse.json([])),
      http.get(nativeApiUrl('/timer'), () => {
        timerFetches += 1
        return HttpResponse.json(makeTimerSnapshot())
      }),
      http.get(nativeApiUrl('/events'), () =>
        new Response('', { status: 200, headers: { 'Content-Type': 'text/event-stream' } }),
      ),
    )

    disposeApp = renderApp('/focus')
    expect(await screen.findByRole('heading', { name: 'Odak' })).toBeVisible()

    await waitFor(() => {
      expect(timerFetches).toBeGreaterThanOrEqual(1)
      expect(mockState.listeners.get('system-wake')?.size).toBeGreaterThan(0)
    })

    const fetchesBeforeWake = timerFetches
    emitTauriEvent('system-wake', null)

    await waitFor(() => {
      expect(timerFetches).toBeGreaterThan(fetchesBeforeWake)
    })
  })

  test('uses Tauri onFocusChanged without double-firing on DOM focus, falling back to DOM focus only if registration throws', async () => {
    const handler = vi.fn()
    const unsubscribe = onWindowFocus(handler)

    await waitFor(() => {
      expect(mockState.focusListeners.size).toBe(1)
    })

    // DOM focus must not fire when Tauri onFocusChanged is active.
    window.dispatchEvent(new Event('focus'))
    expect(handler).not.toHaveBeenCalled()

    // Unfocus does not fire; focus fires once.
    for (const listener of mockState.focusListeners) {
      listener({ payload: false })
      listener({ payload: true })
    }
    expect(handler).toHaveBeenCalledTimes(1)
    unsubscribe()

    // When onFocusChanged throws, fall back to the DOM focus event.
    mockState.onFocusChangedThrow = new Error('Window handle unavailable')
    const fallbackHandler = vi.fn()
    const unsubscribeFallback = onWindowFocus(fallbackHandler)

    await waitFor(() => {
      window.dispatchEvent(new Event('focus'))
      expect(fallbackHandler).toHaveBeenCalledTimes(1)
    })

    unsubscribeFallback()
    window.dispatchEvent(new Event('focus'))
    expect(fallbackHandler).toHaveBeenCalledTimes(1)
  })

  test('should set window fullscreen and report only real fullscreen changes after resizes', async () => {
    await setWindowFullscreen(true)
    expect(mockState.setFullscreen).toHaveBeenCalledWith(true)

    const handler = vi.fn()
    const unsubscribe = onWindowFullscreenChange(handler)
    await waitFor(() => {
      expect(mockState.resizeListeners.size).toBe(1)
    })
    await waitFor(() => {
      expect(handler).toHaveBeenCalledWith(false)
    })

    const resize = () => {
      for (const listener of mockState.resizeListeners) listener()
    }
    mockState.windowFullscreen = true
    resize()
    await waitFor(() => {
      expect(handler).toHaveBeenLastCalledWith(true)
    })
    resize()
    await new Promise((resolve) => setTimeout(resolve, 10))
    expect(handler).toHaveBeenCalledTimes(2)

    mockState.windowFullscreen = false
    resize()
    await waitFor(() => {
      expect(handler).toHaveBeenLastCalledWith(false)
    })
    expect(handler).toHaveBeenCalledTimes(3)

    unsubscribe()
    expect(mockState.resizeListeners.size).toBe(0)
  })

  test('bridges phase 4b commands, events, autostart, version, and updater lifecycle', async () => {
    mockState.invoke.mockImplementation((cmd) => {
      if (cmd === 'shortcuts_get') {
        return Promise.resolve({
          toggle: 'CommandOrControl+Alt+Shift+F',
          capture: 'CommandOrControl+Alt+Shift+N',
        })
      }
      return Promise.resolve(undefined)
    })

    await idleConfig(600)
    expect(mockState.invoke).toHaveBeenCalledWith('idle_config', { thresholdSeconds: 600 })

    await idleConfig(null)
    expect(mockState.invoke).toHaveBeenCalledWith('idle_config', { thresholdSeconds: null })

    await idleReset()
    expect(mockState.invoke).toHaveBeenCalledWith('idle_reset', undefined)

    const pair = await getShortcuts()
    expect(pair).toEqual({
      toggle: 'CommandOrControl+Alt+Shift+F',
      capture: 'CommandOrControl+Alt+Shift+N',
    })

    await setShortcuts({ toggle: 'Ctrl+Alt+K', capture: 'Ctrl+Alt+L' })
    expect(mockState.invoke).toHaveBeenCalledWith('shortcuts_set', {
      toggle: 'Ctrl+Alt+K',
      capture: 'Ctrl+Alt+L',
    })

    await toggleMini()
    expect(mockState.invoke).toHaveBeenCalledWith('mini_toggle', undefined)

    mockState.autostartEnabled.mockResolvedValueOnce(true)
    expect(await isAutostartEnabled()).toBe(true)
    await setAutostart(true)
    expect(mockState.autostartEnable).toHaveBeenCalledTimes(1)
    await setAutostart(false)
    expect(mockState.autostartDisable).toHaveBeenCalledTimes(1)

    expect(await getAppVersion()).toBe('0.2.0')

    const idleEvents: IdleReturnedEvent[] = []
    const unsubIdle = onIdleReturned((event) => idleEvents.push(event))
    await waitFor(() => {
      expect(mockState.listeners.get('idle-returned')?.size).toBe(1)
    })
    emitTauriEvent('idle-returned', { sessionId: 'sess-9', fromEpochMs: 1_000, toEpochMs: 601_000 })
    emitTauriEvent('idle-returned', { sessionId: 42 })
    expect(idleEvents).toEqual([{ sessionId: 'sess-9', fromEpochMs: 1_000, toEpochMs: 601_000 }])
    unsubIdle()

    const download = vi.fn((onEvent?: (ev: unknown) => void) => {
      onEvent?.({ event: 'Started', data: { contentLength: 100 } })
      onEvent?.({ event: 'Progress', data: { chunkLength: 60 } })
      onEvent?.({ event: 'Finished' })
      return Promise.resolve()
    })
    const install = vi.fn().mockResolvedValue(undefined)
    const close = vi.fn().mockResolvedValue(undefined)
    mockState.updaterCheck.mockResolvedValueOnce({
      version: '0.3.0',
      body: 'Notlar',
      date: '2026-12-17T00:00:00Z',
      download,
      install,
      close,
    })

    const update = await checkForUpdate()
    expect(update).toEqual({
      version: '0.3.0',
      body: 'Notlar',
      date: '2026-12-17T00:00:00Z',
    })

    const progressEvents: UpdateDownloadProgress[] = []
    const aborted = await downloadAndInstallUpdate({
      onProgress: (ev) => progressEvents.push(ev),
      canInstall: () => false,
    })
    expect(aborted).toBe('aborted')
    expect(download).toHaveBeenCalledTimes(1)
    expect(install).not.toHaveBeenCalled()
    expect(progressEvents).toEqual([
      { event: 'Started', contentLength: 100 },
      { event: 'Progress', chunkLength: 60 },
      { event: 'Finished' },
    ])

    // Retrying after timer stops installs without re-downloading.
    const installed = await downloadAndInstallUpdate({ canInstall: () => true })
    expect(installed).toBe('installed')
    expect(download).toHaveBeenCalledTimes(1)
    expect(install).toHaveBeenCalledTimes(1)

    await relaunch()
    expect(mockState.relaunch).toHaveBeenCalledTimes(1)
  })

  test('sends default idle_config at startup, toggles mini timer from TimerSlot, and blocks START while update installs', async () => {
    const originalMatchMedia = Object.getOwnPropertyDescriptor(window, 'matchMedia')
    Object.defineProperty(window, 'matchMedia', {
      writable: true,
      configurable: true,
      value: vi.fn((query: string) => ({
        matches: query === '(min-width: 1024px)',
        media: query,
        onchange: null,
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
        addListener: vi.fn(),
        removeListener: vi.fn(),
        dispatchEvent: vi.fn(),
      })),
    })

    let resolveDownload!: () => void
    const download = vi.fn(
      () =>
        new Promise<void>((resolve) => {
          resolveDownload = resolve
        }),
    )
    const install = vi.fn().mockResolvedValue(undefined)
    mockState.updaterCheck.mockResolvedValueOnce({
      version: '0.3.0',
      body: null,
      date: null,
      download,
      install,
      close: vi.fn().mockResolvedValue(undefined),
    })

    const sentCommands: Array<Record<string, unknown>> = []
    mockState.invoke.mockImplementation((cmd) => {
      if (cmd === 'secret_get') return Promise.resolve('refresh-v1')
      if (cmd === 'secret_set') return Promise.resolve(undefined)
      if (cmd === 'shortcuts_get') {
        return Promise.resolve({
          toggle: 'CommandOrControl+Alt+Shift+F',
          capture: 'CommandOrControl+Alt+Shift+N',
        })
      }
      return Promise.resolve(undefined)
    })

    server.use(
      http.post(nativeApiUrl('/auth/refresh'), () =>
        HttpResponse.json({ ...tokens, refreshToken: 'refresh-v2' }),
      ),
      http.get(nativeApiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
      http.get(nativeApiUrl('/tags'), () => HttpResponse.json([])),
      http.get(nativeApiUrl('/tasks'), () => HttpResponse.json([])),
      http.get(nativeApiUrl('/day-plans/:date'), ({ params }) =>
        HttpResponse.json({ date: String(params.date), taskIds: [] }),
      ),
      http.get(nativeApiUrl('/sessions'), () => HttpResponse.json([])),
      http.get(nativeApiUrl('/weeks/:weekStart'), () =>
        HttpResponse.json({
          weekStart: '2026-12-14',
          focusedSeconds: 0,
          goalSeconds: 36000,
          days: [],
          byProject: [],
          byTag: [],
          tasksDone: [],
          waitingOn: [],
          resumeNotes: [],
          markdown: '',
        }),
      ),
      http.get(nativeApiUrl('/timer'), () => HttpResponse.json(makeTimerSnapshot())),
      http.get(nativeApiUrl('/events'), () =>
        new Response('', { status: 200, headers: { 'Content-Type': 'text/event-stream' } }),
      ),
      http.post(nativeApiUrl('/timer/commands'), async ({ request }) => {
        const body = await request.json() as Record<string, unknown>
        sentCommands.push(body)
        return HttpResponse.json(makeTimerSnapshot())
      }),
    )

    try {
      const visitor = userEvent.setup()
      disposeApp = renderApp('/')

      await waitFor(() => {
        expect(mockState.invoke).toHaveBeenCalledWith('idle_config', { thresholdSeconds: 600 })
      })

      const miniButton = await screen.findByRole('button', { name: 'Mini zamanlayıcı' })
      await visitor.click(miniButton)
      expect(mockState.invoke).toHaveBeenCalledWith('mini_toggle', undefined)

      // Start update install from banner -> blocks START commands while installing.
      const installButton = await screen.findByRole('button', { name: 'Yükle ve yeniden başlat' })
      await visitor.click(installButton)
      await waitFor(() => {
        expect(download).toHaveBeenCalledTimes(1)
      })

      await visitor.click(screen.getByRole('button', { name: 'Odaklan' }))
      emitTauriEvent('tray-action', 'start-focus')
      await new Promise((resolve) => setTimeout(resolve, 20))
      expect(sentCommands).toHaveLength(0)

      resolveDownload()
      await waitFor(() => {
        expect(install).toHaveBeenCalledTimes(1)
      })
    } finally {
      if (originalMatchMedia) {
        Object.defineProperty(window, 'matchMedia', originalMatchMedia)
      } else {
        delete (window as Partial<Window>).matchMedia
      }
    }
  })
})
