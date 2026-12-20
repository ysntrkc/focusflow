import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import type { OfflineSyncRequest, TimerCommand, TimerSnapshot } from '../api/timer'
import {
  apiUrl,
  createIdleEventsResponse,
  defaultSettings,
  makeTask,
  makeTimerSnapshot,
  tokens,
} from '../test/fixtures'
import { renderApp } from '../test/renderApp'

const UUIDV7_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
  http.get(apiUrl('/sessions'), () => HttpResponse.json([])),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  window.localStorage.clear()
  vi.useRealTimers()
  vi.restoreAllMocks()
  server.resetHandlers()
})
afterAll(() => server.close())

test('IDLE with suggested break shows break buttons and Molayı atla reveals focus start', async () => {
  const idleBreak = makeTimerSnapshot({
    version: 3,
    status: 'IDLE',
    phase: 'FOCUS',
    suggestedNextPhase: 'SHORT_BREAK',
  })
  const task = makeTask({ id: 'task-1', title: 'Bölüm 2 özeti', focusMinutes: 40 })
  const commands: TimerCommand[] = []

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(idleBreak)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(idleBreak)),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([task])),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      const body = await request.json() as TimerCommand
      commands.push(body)
      return HttpResponse.json(makeTimerSnapshot({
        version: 4,
        status: 'RUNNING',
        phase: body.phase ?? 'FOCUS',
        sessionId: body.sessionId ?? null,
        taskId: body.taskId ?? null,
        endsAt: new Date(Date.now() + (body.durationSeconds ?? 1500) * 1000).toISOString(),
      }))
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp(`/focus?task=${task.id}`)

  expect(await screen.findByRole('button', { name: 'Kısa mola başlat' })).toBeVisible()
  expect(screen.getByRole('button', { name: 'Molayı atla' })).toBeVisible()
  expect(screen.getByText('05:00')).toBeVisible()

  await visitor.click(screen.getByRole('button', { name: 'Molayı atla' }))
  expect(commands).toHaveLength(0)

  // Prefilled task & its 40 dk preset chip should be selected.
  expect(screen.getByLabelText('Görev')).toHaveValue(task.id)
  expect(screen.getByRole('button', { name: '40 dk' })).toHaveAttribute('aria-pressed', 'true')
  expect(screen.getByRole('button', { name: '25 dk' })).toBeVisible()
  expect(screen.getByRole('button', { name: '50 dk' })).toBeVisible()
  expect(screen.getByRole('button', { name: '90 dk' })).toBeVisible()
  expect(screen.getByText('40:00')).toBeVisible()

  // Collapsed Niyetin field expands on click.
  expect(screen.queryByLabelText('Niyetin')).toBeNull()
  await visitor.click(screen.getByRole('button', { name: 'Niyetin' }))
  await visitor.type(screen.getByLabelText('Niyetin'), 'İlk iki paragrafı bitir')

  await visitor.click(screen.getByRole('button', { name: 'Odaklan' }))

  await waitFor(() => {
    expect(commands).toHaveLength(1)
  })
  expect(commands[0]?.type).toBe('START')
  expect(commands[0]?.commandId).toMatch(UUIDV7_PATTERN)
  expect(commands[0]?.sessionId).toMatch(UUIDV7_PATTERN)
  expect(commands[0]?.expectedVersion).toBe(3)
  expect(commands[0]?.phase).toBe('FOCUS')
  expect(commands[0]?.durationSeconds).toBe(2400)
  expect(commands[0]?.taskId).toBe(task.id)
  expect(commands[0]?.intent).toBe('İlk iki paragrafı bitir')
})

test('RUNNING shows the four controls, updates document.title, switches task, and Space toggles pause/resume', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  // Client clock is 5s behind server clock.
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const taskA = makeTask({ id: 'task-a', title: 'Deney analizi' })
  const taskB = makeTask({ id: 'task-b', title: 'Kaynakça düzenleme' })

  let current: TimerSnapshot = makeTimerSnapshot({
    version: 5,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId: '01940000-0000-7000-8000-000000000500',
    taskId: taskA.id,
    startedAt: '2026-12-15T09:50:05.000Z',
    endsAt: '2026-12-15T10:18:47.000Z', // 18:42 remaining relative to serverTime 10:00:05
    serverTime: '2026-12-15T10:00:05.000Z',
  })

  const sentCommands: TimerCommand[] = []

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(current)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(current)),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([taskA, taskB])),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      const body = await request.json() as TimerCommand
      sentCommands.push(body)

      if (body.type === 'PAUSE') {
        current = {
          ...current,
          version: current.version + 1,
          status: 'PAUSED',
          endsAt: null,
          pausedRemainingSeconds: 1120,
          serverTime: '2026-12-15T10:00:07.000Z',
        }
      } else if (body.type === 'RESUME') {
        current = {
          ...current,
          version: current.version + 1,
          status: 'RUNNING',
          pausedRemainingSeconds: null,
          endsAt: '2026-12-15T10:18:47.000Z',
          serverTime: '2026-12-15T10:00:07.000Z',
        }
      } else if (body.type === 'SWITCH_TASK') {
        current = {
          ...current,
          version: current.version + 1,
          taskId: body.taskId ?? null,
        }
      }
      return HttpResponse.json(current)
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/focus')

  expect(await screen.findByText('18:42')).toBeVisible()
  expect(document.title).toBe('18:42 · Odak')

  expect(screen.getByRole('button', { name: 'Duraklat' })).toBeVisible()
  expect(screen.getByRole('button', { name: '+5 dk' })).toBeVisible()
  expect(screen.getByRole('button', { name: 'Bitir' })).toBeVisible()
  expect(screen.getByRole('button', { name: 'Vazgeç' })).toBeVisible()

  // Space pauses when focus is not inside an input/button.
  act(() => {
    window.dispatchEvent(new KeyboardEvent('keydown', { key: ' ', code: 'Space', bubbles: true }))
  })

  await waitFor(() => {
    expect(screen.getByRole('button', { name: 'Devam et' })).toBeVisible()
  })
  expect(sentCommands[0]?.type).toBe('PAUSE')
  expect(sentCommands[0]?.expectedVersion).toBe(5)
  expect(screen.getByText('18:40')).toBeVisible() // pausedRemainingSeconds = 1120s
  expect(document.title).toBe('FocusFlow')

  // Space resumes from PAUSED.
  act(() => {
    window.dispatchEvent(new KeyboardEvent('keydown', { key: ' ', code: 'Space', bubbles: true }))
  })

  await waitFor(() => {
    expect(screen.getByRole('button', { name: 'Duraklat' })).toBeVisible()
  })
  expect(sentCommands[1]?.type).toBe('RESUME')
  expect(sentCommands[1]?.expectedVersion).toBe(6)

  // Switching task sends SWITCH_TASK.
  await visitor.selectOptions(screen.getByLabelText('Görev'), taskB.id)
  await waitFor(() => {
    expect(sentCommands[2]?.type).toBe('SWITCH_TASK')
    expect(sentCommands[2]?.taskId).toBe(taskB.id)
  })
})

test('409 command conflict replaces timer cache with problem snapshot and shows notice', async () => {
  const initial = makeTimerSnapshot({
    version: 7,
    status: 'RUNNING',
    phase: 'FOCUS',
    endsAt: new Date(Date.now() + 10 * 60 * 1000).toISOString(),
  })
  const serverPaused = makeTimerSnapshot({
    version: 9,
    status: 'PAUSED',
    phase: 'FOCUS',
    pausedRemainingSeconds: 420,
  })

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(initial)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(initial)),
    http.post(apiUrl('/timer/commands'), () =>
      HttpResponse.json(
        {
          code: 'TIMER_CONFLICT',
          title: 'Conflict',
          detail: 'Version mismatch',
          status: 409,
          instance: '/api/v1/timer/commands',
          traceId: 'trace-1',
          type: 'about:blank',
          snapshot: serverPaused,
        },
        { status: 409, headers: { 'Content-Type': 'application/problem+json' } },
      ),
    ),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  const pauseButton = await screen.findByRole('button', { name: 'Duraklat' })
  await visitor.click(pauseButton)

  expect(await screen.findByRole('status')).toHaveTextContent(
    'Zamanlayıcı başka bir cihazda değişti',
  )
  expect(await screen.findByRole('button', { name: 'Devam et' })).toBeVisible()
  expect(screen.getByText('07:00')).toBeVisible()
})

test('network failure applies command locally in offline mode and syncs with the same commandId on reconnect', async () => {
  const initial = makeTimerSnapshot({
    version: 2,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId: '01940000-0000-7000-8000-000000000202',
    startedAt: new Date(Date.now() - 5 * 60 * 1000).toISOString(),
    segmentStartedAt: new Date(Date.now() - 5 * 60 * 1000).toISOString(),
    endsAt: new Date(Date.now() + 15 * 60 * 1000).toISOString(),
    longBreakEvery: 4,
  })

  const receivedCommands: TimerCommand[] = []
  const syncRequests: OfflineSyncRequest[] = []

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(initial)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(initial)),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      receivedCommands.push(await request.json() as TimerCommand)
      return HttpResponse.error()
    }),
    http.post(apiUrl('/timer/offline-sync'), async ({ request }) => {
      const body = await request.json() as OfflineSyncRequest
      syncRequests.push(body)
      return HttpResponse.json({
        result: 'ADOPTED',
        snapshot: makeTimerSnapshot({
          version: 3,
          status: 'PAUSED',
          phase: 'FOCUS',
          sessionId: initial.sessionId,
          startedAt: initial.startedAt,
          pausedRemainingSeconds: body.live.pausedRemainingSeconds ?? 900,
          segments: body.live.segments,
          longBreakEvery: 4,
        }),
      })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  const pauseButton = await screen.findByRole('button', { name: 'Duraklat' })
  await visitor.click(pauseButton)

  expect(await screen.findByRole('button', { name: 'Devam et' })).toBeVisible()
  expect(screen.getByText('Çevrimdışı')).toBeVisible()
  expect(receivedCommands).toHaveLength(1)

  act(() => {
    window.dispatchEvent(new Event('online'))
  })

  await waitFor(() => {
    expect(syncRequests).toHaveLength(1)
  })
  expect(syncRequests[0]?.appliedCommandIds).toEqual([receivedCommands[0]!.commandId])
  expect(syncRequests[0]?.baseVersion).toBe(2)
  await waitFor(() => {
    expect(screen.queryByText('Çevrimdışı')).toBeNull()
  })
})

test('Vazgeç opens confirmation dialog before sending DISCARD', async () => {
  const running = makeTimerSnapshot({
    version: 1,
    status: 'RUNNING',
    phase: 'FOCUS',
    endsAt: new Date(Date.now() + 20 * 60 * 1000).toISOString(),
  })
  const commands: TimerCommand[] = []

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(running)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(running)),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      const body = await request.json() as TimerCommand
      commands.push(body)
      return HttpResponse.json(makeTimerSnapshot({ version: 2, status: 'IDLE' }))
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  await visitor.click(await screen.findByRole('button', { name: 'Vazgeç' }))
  const dialog = await screen.findByRole('dialog', { name: 'Oturumdan vazgeç' })
  expect(commands).toHaveLength(0)

  await visitor.click(within(dialog).getByRole('button', { name: 'Oturumu iptal et' }))

  await waitFor(() => {
    expect(commands).toHaveLength(1)
    expect(commands[0]?.type).toBe('DISCARD')
  })
})

test('requests Notification permission only on first Odaklan click and disables buttons while command is in flight', async () => {
  const requestPermission = vi.fn().mockResolvedValue('granted')
  const originalNotification = globalThis.Notification
  Object.defineProperty(globalThis, 'Notification', {
    configurable: true,
    writable: true,
    value: Object.assign(vi.fn(), {
      permission: 'default',
      requestPermission,
    }),
  })

  const idle = makeTimerSnapshot({ version: 1, status: 'IDLE', suggestedNextPhase: 'FOCUS' })
  let releaseCommand!: () => void
  const commandStarted = new Promise<void>((resolve) => {
    server.use(
      http.get(apiUrl('/timer'), () => HttpResponse.json(idle)),
      http.get(apiUrl('/events'), () => createIdleEventsResponse(idle)),
      http.post(apiUrl('/timer/commands'), async () => {
        resolve()
        await new Promise<void>((done) => {
          releaseCommand = done
        })
        return HttpResponse.json(makeTimerSnapshot({
          version: 2,
          status: 'RUNNING',
          phase: 'FOCUS',
          endsAt: new Date(Date.now() + 25 * 60 * 1000).toISOString(),
        }))
      }),
    )
  })

  try {
    const visitor = userEvent.setup()
    disposeApp = renderApp('/focus')

    const startButton = await screen.findByRole('button', { name: 'Odaklan' })
    expect(requestPermission).not.toHaveBeenCalled()

    await visitor.click(startButton)
    await commandStarted

    expect(requestPermission).toHaveBeenCalledTimes(1)
    expect(startButton).toBeDisabled()

    releaseCommand()
    expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeEnabled()
  } finally {
    Object.defineProperty(globalThis, 'Notification', {
      configurable: true,
      writable: true,
      value: originalNotification,
    })
  }
})

test('rejects discard confirmation when another device starts a different session while the dialog is open (#3)', async () => {
  const encoder = new TextEncoder()
  let sseController: ReadableStreamDefaultController<Uint8Array> | null = null
  const sseStream = new ReadableStream<Uint8Array>({
    start(controller) {
      sseController = controller
    },
  })

  const sessionA = makeTimerSnapshot({
    version: 5,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId: '01940000-0000-7000-8000-000000000aaa',
    endsAt: new Date(Date.now() + 20 * 60 * 1000).toISOString(),
  })
  const sessionB = makeTimerSnapshot({
    version: 7,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId: '01940000-0000-7000-8000-000000000bbb',
    endsAt: new Date(Date.now() + 25 * 60 * 1000).toISOString(),
  })
  const commands: TimerCommand[] = []

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(sessionA)),
    http.get(apiUrl('/events'), () => new Response(sseStream, {
      status: 200,
      headers: { 'Content-Type': 'text/event-stream' },
    })),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      commands.push(await request.json() as TimerCommand)
      return HttpResponse.json(makeTimerSnapshot({ version: 8, status: 'IDLE' }))
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  await visitor.click(await screen.findByRole('button', { name: 'Vazgeç' }))
  const dialog = await screen.findByRole('dialog', { name: 'Oturumdan vazgeç' })

  // Another device discards session A and starts session B while confirmation is open.
  act(() => {
    sseController?.enqueue(encoder.encode(`event: timer\ndata: ${JSON.stringify(sessionB)}\n\n`))
  })

  await visitor.click(within(dialog).getByRole('button', { name: 'Oturumu iptal et' }))

  expect(commands).toHaveLength(0)
  expect(screen.queryByRole('dialog', { name: 'Oturumdan vazgeç' })).toBeNull()
  expect(await screen.findByRole('status')).toHaveTextContent('Zamanlayıcı başka bir cihazda değişti')
})

test('ignores autorepeated Space keydown events so holding Space does not toggle repeatedly (#11)', async () => {
  const running = makeTimerSnapshot({
    version: 3,
    status: 'RUNNING',
    phase: 'FOCUS',
    endsAt: new Date(Date.now() + 15 * 60 * 1000).toISOString(),
  })
  const commands: TimerCommand[] = []

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(running)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(running)),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      const cmd = await request.json() as TimerCommand
      commands.push(cmd)
      return HttpResponse.json(makeTimerSnapshot({
        version: 4,
        status: 'PAUSED',
        phase: 'FOCUS',
        pausedRemainingSeconds: 900,
      }))
    }),
  )

  disposeApp = renderApp('/focus')
  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()

  act(() => {
    window.dispatchEvent(new KeyboardEvent('keydown', { key: ' ', code: 'Space', repeat: true, bubbles: true }))
    window.dispatchEvent(new KeyboardEvent('keydown', { key: ' ', code: 'Space', repeat: true, bubbles: true }))
  })
  expect(commands).toHaveLength(0)

  act(() => {
    window.dispatchEvent(new KeyboardEvent('keydown', { key: ' ', code: 'Space', repeat: false, bubbles: true }))
  })
  await waitFor(() => {
    expect(commands).toHaveLength(1)
    expect(commands[0]?.type).toBe('PAUSE')
  })
})

test('starts flow mode via Akış choice without durationSeconds, hides +5 dk, shows ↑ count-up, and nudges once at threshold', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const idle = makeTimerSnapshot({
    version: 1,
    status: 'IDLE',
    phase: 'FOCUS',
    serverTime: '2026-12-15T10:00:00.000Z',
  })
  const commands: TimerCommand[] = []

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(idle)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(idle)),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      const cmd = await request.json() as TimerCommand
      commands.push(cmd)
      return HttpResponse.json(makeTimerSnapshot({
        version: 2,
        status: 'RUNNING',
        phase: 'FOCUS',
        mode: 'FLOW',
        sessionId: cmd.sessionId ?? '01940000-0000-7000-8000-000000000901',
        startedAt: '2026-12-15T10:00:00.000Z',
        segmentStartedAt: '2026-12-15T10:00:00.000Z',
        endsAt: '2026-12-15T13:00:00.000Z',
        serverTime: '2026-12-15T10:00:00.000Z',
      }))
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/focus')

  const flowChoice = await screen.findByRole('button', { name: 'Akış' })
  await visitor.click(flowChoice)
  expect(flowChoice).toHaveAttribute('aria-pressed', 'true')

  await visitor.click(screen.getByRole('button', { name: 'Odaklan' }))

  await waitFor(() => {
    expect(commands).toHaveLength(1)
  })
  expect(commands[0]?.type).toBe('START')
  expect(commands[0]?.mode).toBe('FLOW')
  expect(commands[0]?.durationSeconds).toBeUndefined()

  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()
  expect(screen.queryByRole('button', { name: '+5 dk' })).toBeNull()
  const countUp = screen.getByText(
    (_, element) => element?.tagName === 'P' && /^↑ \d\d:\d\d$/.test(element.textContent ?? ''),
  )
  expect(countUp).toBeVisible()
  // The arrow sits in a smaller inline span and the line never wraps, so the hero numeral keeps
  // the arrow beside the digits instead of on a line of its own.
  expect(countUp).toHaveClass('whitespace-nowrap')
  expect(countUp.querySelector('span')?.textContent).toBe('↑ ')

  // Advance 25 minutes (settings.focusMinutes) -> nudge notice fires.
  await act(async () => {
    await vi.advanceTimersByTimeAsync(25 * 60 * 1000)
  })
  expect(await screen.findByRole('status')).toHaveTextContent('25 dk oldu — mola ister misin?')
})


