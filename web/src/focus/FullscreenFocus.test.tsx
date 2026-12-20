import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, beforeEach, expect, test, vi } from 'vitest'
import type { TimerCommand, TimerSnapshot } from '../api/timer'
import {
  apiUrl,
  createIdleEventsResponse,
  defaultSettings,
  makeTask,
  makeTimerSnapshot,
  tokens,
} from '../test/fixtures'
import { renderApp } from '../test/renderApp'

const task = makeTask({ id: 'task-a', title: 'Literatür taraması' })

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl('/tasks'), () => HttpResponse.json([task])),
  http.get(apiUrl('/sessions'), () => HttpResponse.json([])),
)
let disposeApp: (() => void) | undefined
let fullscreenElement: Element | null = null
const requestFullscreen = vi.fn()
const exitFullscreen = vi.fn()

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
beforeEach(() => {
  fullscreenElement = null
  requestFullscreen.mockReset()
  exitFullscreen.mockReset()
  requestFullscreen.mockImplementation(function (this: Element) {
    fullscreenElement = document.documentElement
    document.dispatchEvent(new Event('fullscreenchange'))
    return Promise.resolve()
  })
  exitFullscreen.mockImplementation(() => {
    fullscreenElement = null
    document.dispatchEvent(new Event('fullscreenchange'))
    return Promise.resolve()
  })
  Object.defineProperty(document, 'fullscreenElement', {
    configurable: true,
    get: () => fullscreenElement,
  })
  Object.defineProperty(document, 'exitFullscreen', { configurable: true, value: exitFullscreen })
  Object.defineProperty(document.documentElement, 'requestFullscreen', {
    configurable: true,
    value: requestFullscreen,
  })
})
afterEach(() => {
  disposeApp?.()
  window.localStorage.clear()
  vi.useRealTimers()
  vi.restoreAllMocks()
  server.resetHandlers()
})
afterAll(() => server.close())

function running(overrides: Partial<TimerSnapshot> = {}): TimerSnapshot {
  return makeTimerSnapshot({
    version: 5,
    status: 'RUNNING',
    phase: 'FOCUS',
    sessionId: '01940000-0000-7000-8000-000000000500',
    taskId: task.id,
    startedAt: new Date(Date.now() - 60_000).toISOString(),
    endsAt: new Date(Date.now() + 20 * 60_000).toISOString(),
    ...overrides,
  })
}

function serveTimer(initial: TimerSnapshot, sent: TimerCommand[] = []) {
  let current = initial
  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(current)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(current)),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      const body = await request.json() as TimerCommand
      sent.push(body)
      if (body.type === 'PAUSE') {
        current = {
          ...current,
          version: current.version + 1,
          status: 'PAUSED',
          endsAt: null,
          pausedRemainingSeconds: 1100,
        }
      } else if (body.type === 'FINISH') {
        current = makeTimerSnapshot({ version: current.version + 1, status: 'IDLE' })
      }
      return HttpResponse.json(current)
    }),
  )
}

test('should cover the screen with clock, task and controls when Tam ekran is pressed', async () => {
  const sent: TimerCommand[] = []
  serveTimer(running(), sent)
  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  await visitor.click(await screen.findByRole('button', { name: 'Tam ekran' }))

  const overlay = screen.getByRole('region', { name: 'Tam ekran odak' })
  expect(requestFullscreen).toHaveBeenCalledTimes(1)
  expect(within(overlay).getByText('Literatür taraması')).toBeVisible()
  expect(within(overlay).getByText(/^\d\d:\d\d$/)).toBeVisible()

  await visitor.click(within(overlay).getByRole('button', { name: 'Duraklat' }))
  await waitFor(() => {
    expect(within(overlay).getByRole('button', { name: 'Devam et' })).toBeVisible()
  })
  expect(sent[0]?.type).toBe('PAUSE')
})

test('should leave fullscreen and close the view when Escape is pressed', async () => {
  serveTimer(running())
  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  await visitor.click(await screen.findByRole('button', { name: 'Tam ekran' }))
  expect(screen.getByRole('region', { name: 'Tam ekran odak' })).toBeVisible()

  await visitor.keyboard('{Escape}')

  expect(screen.queryByRole('region', { name: 'Tam ekran odak' })).toBeNull()
  expect(exitFullscreen).toHaveBeenCalledTimes(1)
})

test('should close the view when the browser leaves fullscreen on its own', async () => {
  serveTimer(running())
  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  await visitor.click(await screen.findByRole('button', { name: 'Tam ekran' }))
  expect(screen.getByRole('region', { name: 'Tam ekran odak' })).toBeVisible()

  act(() => {
    fullscreenElement = null
    document.dispatchEvent(new Event('fullscreenchange'))
  })

  expect(screen.queryByRole('region', { name: 'Tam ekran odak' })).toBeNull()
  expect(exitFullscreen).not.toHaveBeenCalled()
})

test('should toggle with F and close when the session finishes', async () => {
  const sent: TimerCommand[] = []
  serveTimer(running(), sent)
  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')
  await screen.findByRole('button', { name: 'Tam ekran' })

  act(() => {
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'f', bubbles: true }))
  })
  const overlay = screen.getByRole('region', { name: 'Tam ekran odak' })

  await visitor.click(within(overlay).getByRole('button', { name: 'Bitir' }))

  await waitFor(() => {
    expect(screen.queryByRole('region', { name: 'Tam ekran odak' })).toBeNull()
  })
  expect(sent[0]?.type).toBe('FINISH')
  expect(exitFullscreen).toHaveBeenCalledTimes(1)
})

test('should keep the view in the page when the browser refuses fullscreen', async () => {
  requestFullscreen.mockImplementation(() => Promise.reject(new Error('denied')))
  serveTimer(running({ taskId: null }))
  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  await visitor.click(await screen.findByRole('button', { name: 'Tam ekran' }))
  const overlay = screen.getByRole('region', { name: 'Tam ekran odak' })
  expect(within(overlay).getByText('Odak')).toBeVisible()

  await visitor.click(within(overlay).getByRole('button', { name: 'Tam ekrandan çık' }))

  expect(screen.queryByRole('region', { name: 'Tam ekran odak' })).toBeNull()
  expect(exitFullscreen).not.toHaveBeenCalled()
})

test('should fade the controls after a few still seconds and bring them back on a mouse move', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  serveTimer(running())
  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/focus')

  await visitor.click(await screen.findByRole('button', { name: 'Tam ekran' }))
  const controls = within(screen.getByRole('region', { name: 'Tam ekran odak' }))
    .getByRole('group', { name: 'Zamanlayıcı kontrolleri' })
  expect(controls).toHaveClass('opacity-100')

  act(() => {
    vi.advanceTimersByTime(3100)
  })
  expect(controls).toHaveClass('opacity-0')

  act(() => {
    window.dispatchEvent(new Event('pointermove'))
  })
  expect(controls).toHaveClass('opacity-100')
})

test('should show a rejected command notice inside the fullscreen view', async () => {
  const initial = running({ version: 7 })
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
          snapshot: running({ version: 9, status: 'PAUSED', endsAt: null, pausedRemainingSeconds: 600 }),
        },
        { status: 409, headers: { 'Content-Type': 'application/problem+json' } },
      ),
    ),
  )
  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  await visitor.click(await screen.findByRole('button', { name: 'Tam ekran' }))
  const overlay = screen.getByRole('region', { name: 'Tam ekran odak' })
  await visitor.click(within(overlay).getByRole('button', { name: 'Duraklat' }))

  expect(await within(overlay).findByText('Zamanlayıcı başka bir cihazda değişti')).toBeVisible()
})

test('should undo a fullscreen request that succeeds after the view was closed', async () => {
  let grant: (() => void) | undefined
  requestFullscreen.mockImplementation(() => new Promise<void>((resolve) => {
    grant = () => {
      fullscreenElement = document.documentElement
      document.dispatchEvent(new Event('fullscreenchange'))
      resolve()
    }
  }))
  serveTimer(running())
  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  await visitor.click(await screen.findByRole('button', { name: 'Tam ekran' }))
  await visitor.keyboard('{Escape}')
  expect(screen.queryByRole('region', { name: 'Tam ekran odak' })).toBeNull()
  expect(exitFullscreen).not.toHaveBeenCalled()

  await act(async () => {
    grant?.()
    await Promise.resolve()
  })

  await waitFor(() => {
    expect(exitFullscreen).toHaveBeenCalledTimes(1)
  })
  expect(fullscreenElement).toBeNull()
})

test('should keep Tab and Shift+Tab inside the fullscreen view', async () => {
  serveTimer(running())
  const visitor = userEvent.setup()
  disposeApp = renderApp('/focus')

  await visitor.click(await screen.findByRole('button', { name: 'Tam ekran' }))
  const overlay = screen.getByRole('region', { name: 'Tam ekran odak' })
  const exitButton = within(overlay).getByRole('button', { name: 'Tam ekrandan çık' })
  const finishButton = within(overlay).getByRole('button', { name: 'Bitir' })

  await visitor.keyboard('{Shift>}{Tab}{/Shift}')
  expect(finishButton).toHaveFocus()

  await visitor.tab()
  expect(exitButton).toHaveFocus()

  await visitor.tab({ shift: true })
  expect(finishButton).toHaveFocus()
})
