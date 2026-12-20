import { fireEvent, screen, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import { todayInTimeZone } from '../lib/date'
import { apiUrl, defaultSettings, defaultTimerHandlers, tokens } from '../test/fixtures'
import { renderApp } from '../test/renderApp'

const today = todayInTimeZone(defaultSettings.timeZone)

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl(`/day-plans/${today}`), () => HttpResponse.json({ date: today, taskIds: [] })),
  http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
  http.get(apiUrl('/tags'), () => HttpResponse.json([])),
  ...defaultTimerHandlers(),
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

test('renders bottom nav on a narrow viewport without the desktop rail or timer panel', async () => {
  mockMatchMedia(false)
  disposeApp = renderApp('/')

  const bottomNav = await screen.findByRole('navigation', { name: 'Alt gezinme' })
  expect(within(bottomNav).getByRole('link', { name: 'Bugün' })).toBeVisible()
  expect(within(bottomNav).getByRole('link', { name: 'Odak' })).toBeVisible()
  expect(within(bottomNav).getByRole('button', { name: 'Gelen kutusuna ekle' })).toBeVisible()
  expect(within(bottomNav).getByRole('link', { name: 'Görevler' })).toBeVisible()
  expect(within(bottomNav).getByRole('link', { name: 'Geçmiş' })).toBeVisible()

  expect(screen.queryByRole('navigation', { name: 'Ana gezinme' })).toBeNull()
  expect(screen.queryByRole('complementary', { name: 'Zamanlayıcı' })).toBeNull()
})

test('renders left rail and right timer panel on a wide viewport', async () => {
  mockMatchMedia(true)
  disposeApp = renderApp('/')

  const rail = await screen.findByRole('navigation', { name: 'Ana gezinme' })
  expect(within(rail).getByRole('link', { name: 'Bugün' })).toBeVisible()
  expect(within(rail).getByRole('link', { name: 'Odak' })).toBeVisible()
  expect(within(rail).getByRole('link', { name: 'Görevler' })).toBeVisible()
  expect(within(rail).getByRole('link', { name: 'Gelen kutusu' })).toBeVisible()
  expect(within(rail).getByRole('link', { name: 'Geçmiş' })).toBeVisible()
  expect(within(rail).getByRole('link', { name: 'Ayarlar' })).toBeVisible()

  const timerPanel = screen.getByRole('complementary', { name: 'Zamanlayıcı' })
  expect(await within(timerPanel).findByText('25:00')).toBeVisible()
  expect(within(timerPanel).getByRole('button', { name: 'Odaklan' })).toBeVisible()
  expect(screen.queryByRole('navigation', { name: 'Alt gezinme' })).toBeNull()
})

test('should_open_settings_when_ctrl_comma_is_pressed', async () => {
  mockMatchMedia(true)
  disposeApp = renderApp('/')
  await screen.findByRole('navigation', { name: 'Ana gezinme' })

  fireEvent.keyDown(window, { key: ',', ctrlKey: true })

  expect(await screen.findByLabelText('Odak süresi (dk)')).toBeVisible()
})
