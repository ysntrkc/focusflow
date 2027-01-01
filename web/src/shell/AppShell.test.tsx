import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import { todayInTimeZone } from '../lib/date'
import { apiUrl, defaultSettings, defaultTimerHandlers, makeTask, tokens } from '../test/fixtures'
import { renderApp } from '../test/renderApp'
import { SIDEBAR_COLLAPSED_STORAGE_KEY } from './useSidebarCollapsed'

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

  // The rail can be on screen just before the shell attaches its key listener, so press until it reacts.
  await waitFor(() => {
    fireEvent.keyDown(window, { key: ',', ctrlKey: true })
    expect(window.location.pathname).toMatch(/^\/settings/)
  })

  expect(await screen.findByLabelText('Odak süresi (dk)')).toBeVisible()
})

test('should_collapse_rail_to_icons_and_remember_it_when_toggle_is_pressed', async () => {
  window.localStorage.removeItem(SIDEBAR_COLLAPSED_STORAGE_KEY)
  mockMatchMedia(true)
  disposeApp = renderApp('/')

  const rail = await screen.findByRole('navigation', { name: 'Ana gezinme' })
  expect(within(rail).getByText('Görevler')).toBeVisible()

  fireEvent.click(within(rail).getByRole('button', { name: 'Kenar çubuğunu daralt' }))

  expect(within(rail).queryByText('Görevler')).toBeNull()
  expect(within(rail).getByRole('link', { name: 'Görevler' })).toBeVisible()
  expect(within(rail).getByRole('button', { name: 'Hızlı ekle' })).toBeVisible()
  expect(window.localStorage.getItem(SIDEBAR_COLLAPSED_STORAGE_KEY)).toBe('true')

  fireEvent.click(within(rail).getByRole('button', { name: 'Kenar çubuğunu genişlet' }))

  expect(within(rail).getByText('Görevler')).toBeVisible()
  expect(window.localStorage.getItem(SIDEBAR_COLLAPSED_STORAGE_KEY)).toBeNull()
})

test('should_start_collapsed_when_collapse_was_saved', async () => {
  window.localStorage.setItem(SIDEBAR_COLLAPSED_STORAGE_KEY, 'true')
  mockMatchMedia(true)
  disposeApp = renderApp('/')

  const rail = await screen.findByRole('navigation', { name: 'Ana gezinme' })
  expect(within(rail).getByRole('button', { name: 'Kenar çubuğunu genişlet' })).toBeVisible()
  expect(within(rail).queryByText('Analiz')).toBeNull()
  window.localStorage.removeItem(SIDEBAR_COLLAPSED_STORAGE_KEY)
})

test('should_group_rail_links_and_pin_quick_add_above_settings_when_viewport_is_wide', async () => {
  mockMatchMedia(true)
  disposeApp = renderApp('/')

  const rail = await screen.findByRole('navigation', { name: 'Ana gezinme' })
  const work = within(rail).getByRole('group', { name: 'Çalış' })
  const review = within(rail).getByRole('group', { name: 'Geriye bak' })
  expect(within(work).getAllByRole('link').map((link) => link.textContent)).toEqual([
    'Bugün',
    'Odak',
    'Görevler',
    'Gelen kutusu',
  ])
  expect(within(review).getAllByRole('link').map((link) => link.textContent)).toEqual([
    'Geçmiş',
    'Haftalık özet',
    'Analiz',
  ])

  const quickAdd = within(rail).getByRole('button', { name: /Hızlı ekle/ })
  const settings = within(rail).getByRole('link', { name: 'Ayarlar' })
  expect(within(work).queryByRole('link', { name: 'Ayarlar' })).toBeNull()
  expect(within(review).queryByRole('link', { name: 'Ayarlar' })).toBeNull()
  expect(quickAdd.compareDocumentPosition(settings) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
  const railLinks = within(rail).getAllByRole('link')
  expect(railLinks.at(-1)).toBe(settings)
})

test('should_show_pending_count_on_inbox_link_when_inbox_has_items', async () => {
  server.use(
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      if (statuses.length === 1 && statuses[0] === 'INBOX') {
        return HttpResponse.json([
          makeTask({ id: 'inbox-1', title: 'Bir', status: 'INBOX' }),
          makeTask({ id: 'inbox-2', title: 'İki', status: 'INBOX' }),
          makeTask({ id: 'inbox-3', title: 'Üç', status: 'INBOX' }),
        ])
      }
      return HttpResponse.json([])
    }),
  )
  mockMatchMedia(true)
  disposeApp = renderApp('/')

  const rail = await screen.findByRole('navigation', { name: 'Ana gezinme' })
  const inbox = await within(rail).findByRole('link', { name: 'Gelen kutusu, 3 bekleyen' })
  expect(within(inbox).getByTestId('inbox-badge')).toHaveTextContent('3')
})
