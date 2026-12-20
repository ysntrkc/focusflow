import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import type { TimerCommand, UpdateSessionRequest } from '../api/timer'
import {
  apiUrl,
  defaultSettings,
  makeSession,
  makeTask,
  makeTimerSnapshot,
  tokens,
} from '../test/fixtures'
import { renderApp } from '../test/renderApp'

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
  Object.defineProperty(document, 'visibilityState', {
    configurable: true,
    value: 'visible',
  })
  vi.restoreAllMocks()
  server.resetHandlers()
})
afterAll(() => server.close())

function createControllableSseStream() {
  const encoder = new TextEncoder()
  let controllerRef: ReadableStreamDefaultController<Uint8Array> | null = null
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      controllerRef = controller
    },
  })
  return {
    response: new Response(stream, {
      status: 200,
      headers: { 'Content-Type': 'text/event-stream' },
    }),
    send(event: string, data: unknown) {
      controllerRef?.enqueue(encoder.encode(`event: ${event}\ndata: ${JSON.stringify(data)}\n\n`))
    },
    close() {
      controllerRef?.close()
    },
  }
}

test('session-completed SSE event opens Nerede kaldın? sheet, saves PATCH with If-Match, and offers suggested break', async () => {
  const task = makeTask({
    id: 'task-thesis',
    title: 'Bölüm 4 deneyleri',
    resumeNote: 'Önceki kaldığım yer',
    returnLink: 'https://overleaf.example/doc',
  })
  const sessionId = '01940000-0000-7000-8000-000000000777'
  const runningSnapshot = makeTimerSnapshot({
    version: 10,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId,
    taskId: task.id,
    endsAt: new Date(Date.now() + 60_000).toISOString(),
  })
  const completedSnapshot = makeTimerSnapshot({
    version: 11,
    status: 'IDLE',
    phase: 'FOCUS',
    suggestedNextPhase: 'SHORT_BREAK',
    lastCompletedSessionId: sessionId,
  })
  const completedSession = makeSession({
    id: sessionId,
    version: 2,
    segments: [{ taskId: task.id, startedAt: '2026-12-15T09:00:00Z', endedAt: '2026-12-15T09:25:00Z' }],
  })

  const sse = createControllableSseStream()
  let patchIfMatch: string | null = null
  let patchBody: UpdateSessionRequest | undefined
  let tasksFetchCount = 0
  const startedCommands: TimerCommand[] = []

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(runningSnapshot)),
    http.get(apiUrl('/events'), () => sse.response),
    http.get(apiUrl('/tasks'), () => {
      tasksFetchCount += 1
      return HttpResponse.json([task])
    }),
    http.get(apiUrl('/sessions'), () => HttpResponse.json([completedSession])),
    http.patch(apiUrl(`/sessions/${sessionId}`), async ({ request }) => {
      patchIfMatch = request.headers.get('If-Match')
      patchBody = await request.json() as UpdateSessionRequest
      return HttpResponse.json({
        ...completedSession,
        resumeNote: patchBody.resumeNote ?? null,
        returnLink: patchBody.returnLink ?? null,
        version: 3,
      })
    }),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      const cmd = await request.json() as TimerCommand
      startedCommands.push(cmd)
      return HttpResponse.json(makeTimerSnapshot({
        version: 12,
        status: 'RUNNING',
        phase: cmd.phase ?? 'SHORT_BREAK',
        endsAt: new Date(Date.now() + 300_000).toISOString(),
      }))
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()

  // Push completed timer snapshot and session-completed event over SSE.
  act(() => {
    sse.send('timer', completedSnapshot)
    sse.send('session-completed', { sessionId })
  })

  const sheet = await screen.findByRole('dialog', { name: 'Nerede kaldın?' })
  expect(sheet).toBeVisible()

  const noteInput = within(sheet).getByLabelText('Kaldığın yer')
  const linkInput = within(sheet).getByLabelText('Dönüş bağlantısı')
  await waitFor(() => {
    expect(noteInput).toHaveValue('Önceki kaldığım yer')
    expect(linkInput).toHaveValue('https://overleaf.example/doc')
  })

  await visitor.clear(noteInput)
  await visitor.type(noteInput, 'Tablo 3 grafiği kaldı')
  await visitor.clear(linkInput)
  await visitor.type(linkInput, 'https://overleaf.example/section-4')

  const tasksCountBeforeSave = tasksFetchCount
  await visitor.click(within(sheet).getByRole('button', { name: 'Kaydet' }))

  await waitFor(() => {
    expect(patchIfMatch).toBe('2')
    expect(patchBody).toEqual({
      resumeNote: 'Tablo 3 grafiği kaldı',
      returnLink: 'https://overleaf.example/section-4',
    })
  })

  // Invalidating tasks refetches task data after session note update.
  await waitFor(() => {
    expect(tasksFetchCount).toBeGreaterThan(tasksCountBeforeSave)
  })

  // Offers the suggested short break after saving.
  const breakButton = await within(sheet).findByRole('button', { name: 'Kısa mola başlat' })
  await visitor.click(breakButton)

  await waitFor(() => {
    expect(startedCommands).toHaveLength(1)
    expect(startedCommands[0]?.type).toBe('START')
    expect(startedCommands[0]?.phase).toBe('SHORT_BREAK')
    expect(startedCommands[0]?.durationSeconds).toBe(300)
  })
  expect(screen.queryByRole('dialog', { name: 'Nerede kaldın?' })).toBeNull()
})

test('ignores older SSE timer snapshot versions while accepting newer versions', async () => {
  const initialV5 = makeTimerSnapshot({
    version: 5,
    status: 'PAUSED',
    phase: 'FOCUS',
    pausedRemainingSeconds: 600,
  })
  const staleV4 = makeTimerSnapshot({
    version: 4,
    status: 'PAUSED',
    phase: 'FOCUS',
    pausedRemainingSeconds: 1500,
  })
  const newerV6 = makeTimerSnapshot({
    version: 6,
    status: 'PAUSED',
    phase: 'FOCUS',
    pausedRemainingSeconds: 900,
  })

  const sse = createControllableSseStream()

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(initialV5)),
    http.get(apiUrl('/events'), () => sse.response),
  )

  disposeApp = renderApp('/focus')
  expect(await screen.findByText('10:00')).toBeVisible()

  act(() => {
    sse.send('timer', staleV4)
  })
  expect(screen.getByText('10:00')).toBeVisible()
  expect(screen.queryByText('25:00')).toBeNull()

  act(() => {
    sse.send('timer', newerV6)
  })
  expect(await screen.findByText('15:00')).toBeVisible()
})

test('dismissing Nerede kaldın? sheet saves nothing and initial lastCompletedSessionId does not open it', async () => {
  const existingDoneId = '01940000-0000-7000-8000-000000000111'
  const newDoneId = '01940000-0000-7000-8000-000000000222'
  const initialIdle = makeTimerSnapshot({
    version: 1,
    status: 'IDLE',
    lastCompletedSessionId: existingDoneId,
  })
  const sse = createControllableSseStream()
  const patchSpy = vi.fn()

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(initialIdle)),
    http.get(apiUrl('/events'), () => sse.response),
    http.patch(apiUrl('/sessions/:id'), () => {
      patchSpy()
      return HttpResponse.json(makeSession({ id: newDoneId }))
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  expect(await screen.findByRole('button', { name: 'Odaklan' })).toBeVisible()
  // Baseline existing lastCompletedSessionId must NOT open the sheet on load.
  expect(screen.queryByRole('dialog', { name: 'Nerede kaldın?' })).toBeNull()

  act(() => {
    sse.send('session-completed', { sessionId: newDoneId })
  })

  const sheet = await screen.findByRole('dialog', { name: 'Nerede kaldın?' })
  await visitor.click(within(sheet).getByRole('button', { name: 'Atla' }))

  expect(screen.queryByRole('dialog', { name: 'Nerede kaldın?' })).toBeNull()
  expect(patchSpy).not.toHaveBeenCalled()
})

test('shows a system notification instead of opening the sheet when the tab is hidden', async () => {
  const notificationCtor = vi.fn()
  const originalNotification = globalThis.Notification
  Object.defineProperty(globalThis, 'Notification', {
    configurable: true,
    writable: true,
    value: Object.assign(notificationCtor, {
      permission: 'granted',
      requestPermission: vi.fn().mockResolvedValue('granted'),
    }),
  })

  const sessionId = '01940000-0000-7000-8000-000000000888'
  const running = makeTimerSnapshot({
    version: 2,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId,
    endsAt: new Date(Date.now() + 60_000).toISOString(),
  })
  const sse = createControllableSseStream()

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(running)),
    http.get(apiUrl('/events'), () => sse.response),
  )

  try {
    disposeApp = renderApp('/focus')
    expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()

    Object.defineProperty(document, 'visibilityState', {
      configurable: true,
      value: 'hidden',
    })

    act(() => {
      sse.send('session-completed', { sessionId })
    })

    await waitFor(() => {
      expect(notificationCtor).toHaveBeenCalledWith(
        'Odak tamamlandı',
        expect.objectContaining({ body: expect.any(String) as unknown }),
      )
    })
    expect(screen.queryByRole('dialog', { name: 'Nerede kaldın?' })).toBeNull()
  } finally {
    Object.defineProperty(globalThis, 'Notification', {
      configurable: true,
      writable: true,
      value: originalNotification,
    })
  }
})

test('waits for the authoritative last segment before prefilling so switching A->B while paused does not overwrite A with B notes (#5)', async () => {
  const taskA = makeTask({
    id: 'task-a',
    title: 'Görev A',
    resumeNote: null,
    returnLink: null,
  })
  const taskB = makeTask({
    id: 'task-b',
    title: 'Görev B',
    resumeNote: 'B görevinin özel notu',
    returnLink: 'https://example.com/task-b',
  })
  const sessionId = '01940000-0000-7000-8000-000000000555'
  // User was paused on B (switched from A to B while paused), then finished without resuming.
  const pausedOnB = makeTimerSnapshot({
    version: 4,
    status: 'PAUSED',
    phase: 'FOCUS',
    sessionId,
    taskId: taskB.id,
    startedAt: '2026-12-15T09:00:00Z',
    pausedRemainingSeconds: 600,
  })
  const completedSnapshot = makeTimerSnapshot({
    version: 5,
    status: 'IDLE',
    phase: 'FOCUS',
    lastCompletedSessionId: sessionId,
  })
  const authoritativeSession = makeSession({
    id: sessionId,
    version: 1,
    resumeNote: null,
    returnLink: null,
    segments: [{ taskId: taskA.id, startedAt: '2026-12-15T09:00:00Z', endedAt: '2026-12-15T09:15:00Z' }],
  })

  const sse = createControllableSseStream()
  let releaseSessions!: () => void
  const sessionsGate = new Promise<void>((resolve) => { releaseSessions = resolve })
  let patchBody: UpdateSessionRequest | undefined

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(pausedOnB)),
    http.get(apiUrl('/events'), () => sse.response),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([taskA, taskB])),
    http.get(apiUrl('/sessions'), async () => {
      await sessionsGate
      return HttpResponse.json([authoritativeSession])
    }),
    http.patch(apiUrl(`/sessions/${sessionId}`), async ({ request }) => {
      patchBody = await request.json() as UpdateSessionRequest
      return HttpResponse.json({ ...authoritativeSession, version: 2 })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')
  expect(await screen.findByRole('button', { name: 'Devam et' })).toBeVisible()

  act(() => {
    sse.send('timer', completedSnapshot)
    sse.send('session-completed', { sessionId })
  })

  const sheet = await screen.findByRole('dialog', { name: 'Nerede kaldın?' })
  // Before authoritative session resolves: must NOT prefill B's note/link and must NOT allow saving.
  expect(within(sheet).getByLabelText('Kaldığın yer')).toHaveValue('')
  expect(within(sheet).getByLabelText('Dönüş bağlantısı')).toHaveValue('')
  expect(within(sheet).getByRole('button', { name: 'Kaydet' })).toBeDisabled()

  releaseSessions()

  await waitFor(() => {
    expect(within(sheet).getByText('Görev A')).toBeVisible()
    expect(within(sheet).getByRole('button', { name: 'Kaydet' })).toBeEnabled()
  })
  expect(within(sheet).getByLabelText('Kaldığın yer')).toHaveValue('')
  expect(within(sheet).getByLabelText('Dönüş bağlantısı')).toHaveValue('')

  await visitor.click(within(sheet).getByRole('button', { name: 'Kaydet' }))
  await waitFor(() => {
    expect(patchBody).toEqual({ resumeNote: null, returnLink: null })
  })
})

test('resets untouched SessionCompleteSheet fields even when authoritative values become empty (#5)', async () => {
  const sessionId = '01940000-0000-7000-8000-000000000556'
  const running = makeTimerSnapshot({
    version: 4,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId,
    startedAt: '2026-12-15T09:00:00Z',
    endsAt: new Date(Date.now() + 60_000).toISOString(),
  })
  const completed = makeTimerSnapshot({
    version: 5,
    status: 'IDLE',
    phase: 'FOCUS',
    lastCompletedSessionId: sessionId,
  })

  let clearedOnServer = false
  const sse = createControllableSseStream()

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(running)),
    http.get(apiUrl('/events'), () => sse.response),
    http.get(apiUrl('/sessions'), () =>
      HttpResponse.json([
        makeSession({
          id: sessionId,
          version: clearedOnServer ? 2 : 1,
          resumeNote: clearedOnServer ? null : 'Geçici not',
          returnLink: clearedOnServer ? null : 'https://temp.example',
          segments: [{ taskId: null, startedAt: '2026-12-15T09:00:00Z', endedAt: '2026-12-15T09:25:00Z' }],
        }),
      ]),
    ),
  )

  disposeApp = renderApp('/focus')
  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()

  act(() => {
    sse.send('timer', completed)
    sse.send('session-completed', { sessionId })
  })

  const sheet = await screen.findByRole('dialog', { name: 'Nerede kaldın?' })
  const noteInput = within(sheet).getByLabelText('Kaldığın yer')
  const linkInput = within(sheet).getByLabelText('Dönüş bağlantısı')

  await waitFor(() => {
    expect(noteInput).toHaveValue('Geçici not')
    expect(linkInput).toHaveValue('https://temp.example')
  })

  // Trigger a TanStack Query refetch on window focus where server cleared note and link to null.
  clearedOnServer = true
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' })
  act(() => { window.dispatchEvent(new Event('visibilitychange')) })
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' })
  act(() => { window.dispatchEvent(new Event('visibilitychange')) })

  await waitFor(() => {
    expect(noteInput).toHaveValue('')
    expect(linkInput).toHaveValue('')
  })
})

test('fetches sessions paused over 24 hours using startedAt and requires explicit draft reconciliation after 409 conflicts (#6)', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T12:00:00.000Z'))

  const sessionId = '01940000-0000-7000-8000-000000000666'
  const oldStartedAt = '2026-12-12T09:00:00.000Z' // 75 hours ago (> 24h window!)
  const pausedLong = makeTimerSnapshot({
    version: 8,
    status: 'PAUSED',
    phase: 'FOCUS',
    sessionId,
    startedAt: oldStartedAt,
    pausedRemainingSeconds: 300,
    serverTime: '2026-12-15T12:00:00.000Z',
  })
  const completedSnapshot = makeTimerSnapshot({
    version: 9,
    status: 'IDLE',
    phase: 'FOCUS',
    lastCompletedSessionId: sessionId,
    serverTime: '2026-12-15T12:00:01.000Z',
  })

  let currentSession = makeSession({
    id: sessionId,
    startedAt: oldStartedAt,
    endedAt: '2026-12-15T12:00:01.000Z',
    version: 4,
    resumeNote: 'İlk not',
    segments: [{ taskId: null, startedAt: oldStartedAt, endedAt: '2026-12-15T12:00:01.000Z' }],
  })

  const sse = createControllableSseStream()
  const patchCalls: { ifMatch: string | null; body: UpdateSessionRequest }[] = []
  let triggerConflictOnce = true

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(pausedLong)),
    http.get(apiUrl('/events'), () => sse.response),
    http.get(apiUrl('/sessions'), ({ request }) => {
      const url = new URL(request.url)
      const from = url.searchParams.get('from') ?? ''
      const to = url.searchParams.get('to') ?? ''
      // Only return the session when the query window actually covers oldStartedAt.
      if (from && to && Date.parse(from) <= Date.parse(oldStartedAt) && Date.parse(to) >= Date.parse(oldStartedAt)) {
        return HttpResponse.json([currentSession])
      }
      return HttpResponse.json([])
    }),
    http.patch(apiUrl(`/sessions/${sessionId}`), async ({ request }) => {
      const ifMatch = request.headers.get('If-Match')
      const body = await request.json() as UpdateSessionRequest
      patchCalls.push({ ifMatch, body })

      if (triggerConflictOnce) {
        triggerConflictOnce = false
        // Concurrent edit bumped version to 5 with a different note.
        currentSession = {
          ...currentSession,
          version: 5,
          resumeNote: 'Diğer cihazın notu',
        }
        return HttpResponse.json({ detail: 'Version conflict' }, { status: 409 })
      }

      currentSession = {
        ...currentSession,
        version: currentSession.version + 1,
        resumeNote: body.resumeNote ?? null,
        returnLink: body.returnLink ?? null,
      }
      return HttpResponse.json(currentSession)
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/focus')
  expect(await screen.findByRole('button', { name: 'Devam et' })).toBeVisible()

  act(() => {
    sse.send('timer', completedSnapshot)
    sse.send('session-completed', { sessionId })
  })

  const sheet = await screen.findByRole('dialog', { name: 'Nerede kaldın?' })
  const noteInput = within(sheet).getByLabelText('Kaldığın yer')

  // Session paused >24h must still be fetched and resolved (version 4).
  await waitFor(() => {
    expect(noteInput).toHaveValue('İlk not')
    expect(within(sheet).getByRole('button', { name: 'Kaydet' })).toBeEnabled()
  })

  await visitor.clear(noteInput)
  await visitor.type(noteInput, 'Benim taslağım')
  await visitor.click(within(sheet).getByRole('button', { name: 'Kaydet' }))

  await waitFor(() => {
    expect(patchCalls).toHaveLength(1)
    expect(patchCalls[0]?.ifMatch).toBe('4')
  })

  // After 409 refetch advances server version to 5, Kaydet stays disabled until explicit reconciliation.
  await waitFor(() => {
    expect(within(sheet).getByText(/Diğer cihazın notu/)).toBeVisible()
  })
  expect(noteInput).toHaveValue('Benim taslağım')
  expect(within(sheet).getByRole('button', { name: 'Kaydet' })).toBeDisabled()

  // Explicitly choose to keep local draft on top of the latest version (v5).
  await visitor.click(within(sheet).getByRole('button', { name: 'Taslağımla devam et' }))
  expect(within(sheet).getByRole('button', { name: 'Kaydet' })).toBeEnabled()

  await visitor.click(within(sheet).getByRole('button', { name: 'Kaydet' }))
  await waitFor(() => {
    expect(patchCalls).toHaveLength(2)
    expect(patchCalls[1]).toEqual({
      ifMatch: '5',
      body: { resumeNote: 'Benim taslağım', returnLink: null },
    })
  })
})

test('retains pending completion prompt while tab is hidden with notifications denied and opens sheet on next visible transition (#7)', async () => {
  const notificationCtor = vi.fn()
  const originalNotification = globalThis.Notification
  Object.defineProperty(globalThis, 'Notification', {
    configurable: true,
    writable: true,
    value: Object.assign(notificationCtor, {
      permission: 'denied',
      requestPermission: vi.fn().mockResolvedValue('denied'),
    }),
  })

  const sessionId = '01940000-0000-7000-8000-000000000999'
  const running = makeTimerSnapshot({
    version: 2,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId,
    endsAt: new Date(Date.now() + 60_000).toISOString(),
  })
  const completed = makeTimerSnapshot({
    version: 3,
    status: 'IDLE',
    phase: 'FOCUS',
    lastCompletedSessionId: sessionId,
  })
  const sse = createControllableSseStream()

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(running)),
    http.get(apiUrl('/events'), () => sse.response),
  )

  try {
    const visitor = userEvent.setup()
    disposeApp = renderApp('/focus')
    expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()

    // Tab goes hidden before completion.
    Object.defineProperty(document, 'visibilityState', {
      configurable: true,
      value: 'hidden',
    })
    act(() => {
      document.dispatchEvent(new Event('visibilitychange'))
    })

    // Completion arrives while hidden with notifications denied.
    act(() => {
      sse.send('timer', completed)
      sse.send('session-completed', { sessionId })
    })

    expect(notificationCtor).not.toHaveBeenCalled()
    expect(screen.queryByRole('dialog', { name: 'Nerede kaldın?' })).toBeNull()

    // Return to tab -> sheet must open automatically.
    Object.defineProperty(document, 'visibilityState', {
      configurable: true,
      value: 'visible',
    })
    act(() => {
      document.dispatchEvent(new Event('visibilitychange'))
    })

    const sheet = await screen.findByRole('dialog', { name: 'Nerede kaldın?' })
    expect(sheet).toBeVisible()

    // Dismissing and toggling visibility again must not reopen the same prompt.
    await visitor.click(within(sheet).getByRole('button', { name: 'Atla' }))
    expect(screen.queryByRole('dialog', { name: 'Nerede kaldın?' })).toBeNull()

    Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' })
    act(() => { document.dispatchEvent(new Event('visibilitychange')) })
    Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' })
    act(() => { document.dispatchEvent(new Event('visibilitychange')) })
    expect(screen.queryByRole('dialog', { name: 'Nerede kaldın?' })).toBeNull()
  } finally {
    Object.defineProperty(globalThis, 'Notification', {
      configurable: true,
      writable: true,
      value: originalNotification,
    })
  }
})

test('shows attendance cutoff line and Kırp button in SessionCompleteSheet for AUTO_COMPLETED sessions', async () => {
  const sessionId = '01940000-0000-7000-8000-000000000aaa'
  const running = makeTimerSnapshot({
    version: 2,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId,
    endsAt: new Date(Date.now() + 60_000).toISOString(),
  })
  const completed = makeTimerSnapshot({
    version: 3,
    status: 'IDLE',
    phase: 'FOCUS',
    lastCompletedSessionId: sessionId,
  })
  let currentSession = makeSession({
    id: sessionId,
    version: 4,
    outcome: 'AUTO_COMPLETED',
    attendedUntil: '2026-12-15T02:12:00Z', // 05:12 Europe/Istanbul
  })

  const sse = createControllableSseStream()
  let trimIfMatch: string | null = null

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(running)),
    http.get(apiUrl('/events'), () => sse.response),
    http.get(apiUrl('/sessions'), () => HttpResponse.json([currentSession])),
    http.post(apiUrl(`/sessions/${sessionId}/trim`), ({ request }) => {
      trimIfMatch = request.headers.get('If-Match')
      currentSession = {
        ...currentSession,
        version: 5,
        attendedUntil: null,
      }
      return new HttpResponse(null, { status: 204 })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')
  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()

  act(() => {
    sse.send('timer', completed)
    sse.send('session-completed', { sessionId })
  })

  const sheet = await screen.findByRole('dialog', { name: 'Nerede kaldın?' })
  expect(await within(sheet).findByText("Cihaz 05:12'den sonra sessizdi")).toBeVisible()

  await visitor.click(within(sheet).getByRole('button', { name: 'Kırp' }))
  await waitFor(() => {
    expect(trimIfMatch).toBe('4')
    expect(within(sheet).queryByText("Cihaz 05:12'den sonra sessizdi")).toBeNull()
  })
})

test('offers Devam et before break when a 5-minute focus session completes and starts normal focus on the same task', async () => {
  const task = makeTask({
    id: 'task-quick',
    title: 'Bölüm 1 girişi',
    focusMinutes: 40,
  })
  const sessionId = '01940000-0000-7000-8000-000000000505'
  const running = makeTimerSnapshot({
    version: 5,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId,
    taskId: task.id,
    endsAt: new Date(Date.now() + 60_000).toISOString(),
  })
  const completed = makeTimerSnapshot({
    version: 6,
    status: 'IDLE',
    phase: 'FOCUS',
    suggestedNextPhase: 'SHORT_BREAK',
    lastCompletedSessionId: sessionId,
  })
  const fiveMinSession = makeSession({
    id: sessionId,
    version: 1,
    outcome: 'COMPLETED',
    focusedSeconds: 300,
    segments: [
      { taskId: task.id, startedAt: '2026-12-15T09:00:00Z', endedAt: '2026-12-15T09:05:00Z' },
    ],
  })

  const sse = createControllableSseStream()
  const commands: TimerCommand[] = []

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(running)),
    http.get(apiUrl('/events'), () => sse.response),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([task])),
    http.get(apiUrl('/sessions'), () => HttpResponse.json([fiveMinSession])),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      const cmd = await request.json() as TimerCommand
      commands.push(cmd)
      return HttpResponse.json(makeTimerSnapshot({
        version: 7,
        status: 'RUNNING',
        phase: cmd.phase ?? 'FOCUS',
        sessionId: cmd.sessionId ?? null,
        taskId: cmd.taskId ?? null,
        endsAt: new Date(Date.now() + (cmd.durationSeconds ?? 2400) * 1000).toISOString(),
      }))
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')
  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()

  act(() => {
    sse.send('timer', completed)
    sse.send('session-completed', { sessionId })
  })

  const sheet = await screen.findByRole('dialog', { name: 'Nerede kaldın?' })
  const continueButton = await within(sheet).findByRole('button', { name: 'Devam et' })
  await visitor.click(continueButton)

  await waitFor(() => {
    expect(commands).toHaveLength(1)
  })
  expect(commands[0]?.type).toBe('START')
  expect(commands[0]?.phase).toBe('FOCUS')
  expect(commands[0]?.durationSeconds).toBe(2400)
  expect(commands[0]?.taskId).toBe(task.id)
  expect(screen.queryByRole('dialog', { name: 'Nerede kaldın?' })).toBeNull()
})

test('carries Dağıldım counter into rating sheet, saves rating + distractions, and starts break with suggestedBreakSeconds', async () => {
  const sessionId = '01940000-0000-7000-8000-000000000881'
  const runningFlow = makeTimerSnapshot({
    version: 4,
    status: 'RUNNING',
    phase: 'FOCUS',
    mode: 'FLOW',
    sessionId,
    startedAt: '2026-12-15T09:00:00Z',
    segmentStartedAt: '2026-12-15T09:00:00Z',
    endsAt: new Date(Date.now() + 10_000_000).toISOString(),
  })
  const completedFlow = makeTimerSnapshot({
    version: 5,
    status: 'IDLE',
    phase: 'FOCUS',
    mode: 'TIMED',
    suggestedNextPhase: 'SHORT_BREAK',
    suggestedBreakSeconds: 720,
    lastCompletedSessionId: sessionId,
  })
  const storedFlow = makeSession({
    id: sessionId,
    version: 1,
    mode: 'FLOW',
    outcome: 'COMPLETED',
    focusedSeconds: 3600,
    segments: [
      { taskId: null, startedAt: '2026-12-15T09:00:00Z', endedAt: '2026-12-15T10:00:00Z' },
    ],
  })

  const sse = createControllableSseStream()
  let patchBody: UpdateSessionRequest | undefined
  const startedCommands: TimerCommand[] = []

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(runningFlow)),
    http.get(apiUrl('/events'), () => sse.response),
    http.get(apiUrl('/sessions'), () => HttpResponse.json([storedFlow])),
    http.patch(apiUrl(`/sessions/${sessionId}`), async ({ request }) => {
      patchBody = await request.json() as UpdateSessionRequest
      return HttpResponse.json({
        ...storedFlow,
        rating: patchBody.rating ?? null,
        distractions: patchBody.distractions ?? null,
        version: 2,
      })
    }),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      const cmd = await request.json() as TimerCommand
      startedCommands.push(cmd)
      return HttpResponse.json(makeTimerSnapshot({
        version: 6,
        status: 'RUNNING',
        phase: cmd.phase ?? 'SHORT_BREAK',
        endsAt: new Date(Date.now() + (cmd.durationSeconds ?? 720) * 1000).toISOString(),
      }))
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  const distractButton = await screen.findByRole('button', { name: 'Dağıldım' })
  await visitor.click(distractButton)
  await visitor.click(screen.getByRole('button', { name: 'Dağıldım (1)' }))
  expect(screen.getByRole('button', { name: 'Dağıldım (2)' })).toBeVisible()

  act(() => {
    sse.send('timer', completedFlow)
    sse.send('session-completed', { sessionId })
  })

  const sheet = await screen.findByRole('dialog', { name: 'Nerede kaldın?' })
  const ratingGroup = within(sheet).getByRole('group', { name: 'Odak nasıldı?' })
  expect(within(ratingGroup).getAllByRole('button')).toHaveLength(5)
  await visitor.click(within(ratingGroup).getByRole('button', { name: '4' }))
  await visitor.click(within(sheet).getByRole('button', { name: 'Kaydet' }))

  await waitFor(() => {
    expect(patchBody).toBeDefined()
  })
  expect(patchBody?.rating).toBe(4)
  expect(patchBody?.distractions).toBe(2)

  expect(await within(sheet).findByText('Kısa mola · 12 dk')).toBeVisible()
  await visitor.click(within(sheet).getByRole('button', { name: 'Kısa mola başlat' }))

  await waitFor(() => {
    expect(startedCommands).toHaveLength(1)
  })
  expect(startedCommands[0]?.phase).toBe('SHORT_BREAK')
  expect(startedCommands[0]?.durationSeconds).toBe(720)
})

test('shows flow cap text with last-command cutoff and closes without rating when skipped', async () => {
  const sessionId = '01940000-0000-7000-8000-000000000882'
  const runningFlow = makeTimerSnapshot({
    version: 8,
    status: 'RUNNING',
    phase: 'FOCUS',
    mode: 'FLOW',
    sessionId,
    endsAt: new Date(Date.now() + 10_000_000).toISOString(),
  })
  const cappedFlow = makeTimerSnapshot({
    version: 9,
    status: 'IDLE',
    phase: 'FOCUS',
    mode: 'TIMED',
    suggestedNextPhase: 'SHORT_BREAK',
    suggestedBreakSeconds: 1800,
    lastCompletedSessionId: sessionId,
  })
  // 02:12 UTC = 05:12 in Europe/Istanbul (UTC+3)
  const autoCompletedFlow = makeSession({
    id: sessionId,
    version: 1,
    mode: 'FLOW',
    outcome: 'AUTO_COMPLETED',
    attendedUntil: '2026-12-15T02:12:00Z',
    focusedSeconds: 10_800,
    segments: [
      { taskId: null, startedAt: '2026-12-15T02:00:00Z', endedAt: '2026-12-15T05:00:00Z' },
    ],
  })

  const sse = createControllableSseStream()
  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(runningFlow)),
    http.get(apiUrl('/events'), () => sse.response),
    http.get(apiUrl('/sessions'), () => HttpResponse.json([autoCompletedFlow])),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')
  expect(await screen.findByRole('button', { name: 'Duraklat' })).toBeVisible()

  act(() => {
    sse.send('timer', cappedFlow)
    sse.send('session-completed', { sessionId })
  })

  const sheet = await screen.findByRole('dialog', { name: 'Nerede kaldın?' })
  expect(await within(sheet).findByText('Akış 3 saat sınırında durdu; son işlem 05:12')).toBeVisible()
  expect(within(sheet).queryByText(/Cihaz.*sessizdi/)).toBeNull()
  expect(within(sheet).getByRole('button', { name: 'Kırp' })).toBeVisible()

  // Rating is optional: skipping closes the sheet cleanly.
  await visitor.click(within(sheet).getByRole('button', { name: 'Atla' }))
  expect(screen.queryByRole('dialog', { name: 'Nerede kaldın?' })).toBeNull()
})


