import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test } from 'vitest'
import { apiUrl, defaultSettings, makeTimerSnapshot, tokens, user } from '../test/fixtures'
import { renderApp } from '../test/renderApp'
import { CACHED_USER_STORAGE_KEY, readCachedUser, writeCachedUser } from './AuthProvider'
import { writeCachedTimerSnapshot } from '../timer/offline'

const server = setupServer()
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  window.localStorage.clear()
  server.resetHandlers()
})
afterAll(() => server.close())

test('keeps the user signed in with the cached profile when startup refresh fails with a network error', async () => {
  writeCachedUser(user)
  writeCachedTimerSnapshot(
    user.id,
    makeTimerSnapshot({ version: 2, status: 'IDLE', phase: 'FOCUS' }),
  )

  server.use(
    http.post(apiUrl('/auth/refresh'), () => HttpResponse.error()),
    http.get(apiUrl('/settings'), () => HttpResponse.error()),
    http.get(apiUrl('/tasks'), () => HttpResponse.error()),
    http.get(apiUrl('/timer'), () => HttpResponse.error()),
    http.get(apiUrl('/events'), () => HttpResponse.error()),
    http.get(apiUrl('/sessions'), () => HttpResponse.error()),
  )

  disposeApp = renderApp('/focus')

  // User stays signed in (NOT redirected to /login) and can use the Focus timer offline.
  expect(await screen.findByRole('heading', { name: 'Odak' })).toBeVisible()
  expect(await screen.findByRole('button', { name: 'Odaklan' })).toBeVisible()
  expect(window.location.pathname).toBe('/focus')
  expect(readCachedUser()).toEqual(user)
})

test('clears cached profile and redirects to login when refresh returns 401', async () => {
  writeCachedUser(user)

  server.use(
    http.post(apiUrl('/auth/refresh'), () => HttpResponse.json({ detail: 'Unauthorized' }, { status: 401 })),
  )

  disposeApp = renderApp('/focus')

  expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeVisible()
  expect(window.localStorage.getItem(CACHED_USER_STORAGE_KEY)).toBeNull()
})

test('stores cached profile on sign-in and clears it on sign-out', async () => {
  server.use(
    http.post(apiUrl('/auth/refresh'), () => HttpResponse.json({}, { status: 401 })),
    http.post(apiUrl('/auth/login'), () => HttpResponse.json(tokens)),
    http.post(apiUrl('/auth/logout'), () => new HttpResponse(null, { status: 204 })),
    http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    http.get(apiUrl('/day-plans/:date'), ({ params }) =>
      HttpResponse.json({ date: String(params.date), taskIds: [] }),
    ),
    http.get(apiUrl('/sessions'), () => HttpResponse.json([])),
    http.get(apiUrl('/timer'), () => HttpResponse.json(makeTimerSnapshot())),
    http.get(apiUrl('/events'), () => new Response('', { status: 200, headers: { 'Content-Type': 'text/event-stream' } })),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/login')

  await visitor.type(await screen.findByLabelText('E-posta'), user.email)
  await visitor.type(screen.getByLabelText('Parola'), 'secret-password')
  await visitor.click(screen.getByRole('button', { name: 'Giriş yap' }))

  await waitFor(() => {
    expect(readCachedUser()).toEqual(user)
  })

  // Navigate to Settings and sign out.
  await visitor.click(await screen.findByRole('link', { name: 'Ayarlar' }))
  await visitor.click(await screen.findByRole('link', { name: 'Hesap' }))
  await visitor.click(await screen.findByRole('button', { name: 'Çıkış yap' }))

  expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeVisible()
  expect(window.localStorage.getItem(CACHED_USER_STORAGE_KEY)).toBeNull()
})
