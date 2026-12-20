import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import type { TimerCommand } from '../api/timer'
import { todayInTimeZone } from '../lib/date'
import {
  apiUrl,
  createIdleEventsResponse,
  defaultSettings,
  makeTask,
  makeTimerSnapshot,
  tokens,
} from '../test/fixtures'
import { renderApp } from '../test/renderApp'

const today = todayInTimeZone(defaultSettings.timeZone)

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl(`/day-plans/${today}`), () => HttpResponse.json({ date: today, taskIds: [] })),
  http.get(apiUrl('/sessions'), () => HttpResponse.json([])),
)
let disposeApp: (() => void) | undefined

function mockMatchMedia(matchesDesktop: boolean) {
  Object.defineProperty(window, 'matchMedia', {
    writable: true,
    configurable: true,
    value: vi.fn((query: string) => ({
      matches: query === '(min-width: 1024px)' ? matchesDesktop : false,
      media: query,
      onchange: null,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      addListener: vi.fn(),
      removeListener: vi.fn(),
      dispatchEvent: vi.fn(),
    })),
  })
}

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  vi.restoreAllMocks()
  delete (window as Partial<Window>).matchMedia
  server.resetHandlers()
})
afterAll(() => server.close())

test('phone hides top strip when IDLE and shows active strip with pause button and /focus link when RUNNING', async () => {
  mockMatchMedia(false)

  const task = makeTask({ id: 'task-phone', title: 'Giriş bölümünü düzenle' })
  const running = makeTimerSnapshot({
    version: 3,
    status: 'RUNNING',
    phase: 'FOCUS',
    taskId: task.id,
    endsAt: new Date(Date.now() + 18 * 60 * 1000).toISOString(),
  })
  const commands: TimerCommand[] = []

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(running)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(running)),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([task])),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      const body = await request.json() as TimerCommand
      commands.push(body)
      return HttpResponse.json(makeTimerSnapshot({
        version: 4,
        status: 'PAUSED',
        phase: 'FOCUS',
        taskId: task.id,
        pausedRemainingSeconds: 1080,
      }))
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/')

  const stripLink = await screen.findByRole('link', { name: /Giriş bölümünü düzenle/ })
  expect(stripLink).toHaveAttribute('href', '/focus')

  const pauseButton = screen.getByRole('button', { name: 'Duraklat' })
  await visitor.click(pauseButton)

  await waitFor(() => {
    expect(commands[0]?.type).toBe('PAUSE')
    expect(screen.getByRole('button', { name: 'Devam et' })).toBeVisible()
  })
})

test('desktop right panel shows remaining time, phase, task, controls, and Kaldığın yer with Aç link', async () => {
  mockMatchMedia(true)

  const task = makeTask({
    id: 'task-desk',
    title: 'Bölüm 3.2 bulguları',
    resumeNote: 'Grafik 4 eksenlerini düzelt',
    returnLink: 'https://overleaf.example/ch3',
  })
  const paused = makeTimerSnapshot({
    version: 2,
    status: 'PAUSED',
    phase: 'FOCUS',
    taskId: task.id,
    pausedRemainingSeconds: 1122, // 18:42
  })

  server.use(
    http.get(apiUrl('/timer'), () => HttpResponse.json(paused)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(paused)),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([task])),
  )

  disposeApp = renderApp('/')

  const panel = await screen.findByRole('complementary', { name: 'Zamanlayıcı' })
  expect(await within(panel).findByText('18:42')).toBeVisible()
  expect(within(panel).getByText('Odak · Duraklatıldı')).toBeVisible()
  expect(within(panel).getByText('Bölüm 3.2 bulguları')).toBeVisible()
  expect(within(panel).getByRole('button', { name: 'Devam et' })).toBeVisible()
  expect(within(panel).getByRole('button', { name: 'Bitir' })).toBeVisible()
  expect(within(panel).getByRole('button', { name: '+5 dk' })).toBeVisible()
  expect(within(panel).getByText('Kaldığın yer')).toBeVisible()
  expect(within(panel).getByText('Grafik 4 eksenlerini düzelt')).toBeVisible()
  expect(within(panel).getByRole('link', { name: 'Aç' })).toHaveAttribute(
    'href',
    'https://overleaf.example/ch3',
  )
})
