import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test } from 'vitest'
import { todayInTimeZone } from './lib/date'
import { apiUrl, defaultSettings, defaultTimerHandlers, tokens } from './test/fixtures'
import { renderApp } from './test/renderApp'

const today = todayInTimeZone(defaultSettings.timeZone)

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl(`/day-plans/${today}`), () => HttpResponse.json({ date: today, taskIds: [] })),
  http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
  ...defaultTimerHandlers(),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  server.resetHandlers()
})
afterAll(() => server.close())

test.each(['/login', '/register', '/settings/invites'])(
  'redirects a restored standard user from %s to home',
  async (path) => {
    disposeApp = renderApp(path)

    expect(await screen.findByRole('heading', { name: 'Bugün' })).toBeVisible()
    expect(window.location.pathname).toBe('/')
    expect(screen.queryByRole('link', { name: 'Davetleri yönet' })).toBeNull()
  },
)

test('signs out a restored session from settings and redirects to login', async () => {
  server.use(http.post(apiUrl('/auth/logout'), ({ request }) => {
    expect(request.headers.get('Authorization')).toBe(`Bearer ${tokens.accessToken}`)
    return new HttpResponse(null, { status: 204 })
  }))
  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/account')

  await visitor.click(await screen.findByRole('button', { name: 'Çıkış yap' }))

  expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeVisible()
  expect(window.location.pathname).toBe('/login')
})
