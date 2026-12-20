import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import { apiUrl } from '../test/fixtures'
import { renderApp } from '../test/renderApp'

const refresh = vi.fn(() => HttpResponse.json({}, { status: 401 }))
const server = setupServer(http.post(apiUrl('/auth/refresh'), refresh))
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  refresh.mockClear()
  server.resetHandlers()
})
afterAll(() => server.close())

test('shows the server message for bad credentials without retrying login', async () => {
  const login = vi.fn(() => HttpResponse.json(
    { detail: 'E-posta veya parola hatalı.' },
    { status: 401, headers: { 'Content-Type': 'application/problem+json' } },
  ))
  server.use(http.post(apiUrl('/auth/login'), login))
  const keyboard = userEvent.setup()
  disposeApp = renderApp('/')

  await keyboard.type(await screen.findByLabelText('E-posta'), 'deniz@example.com')
  await keyboard.tab()
  await keyboard.keyboard('yanlis-parola{Enter}')

  expect(await screen.findByRole('alert')).toHaveTextContent('E-posta veya parola hatalı.')
  expect(screen.getByRole('button', { name: 'Giriş yap' })).toBeEnabled()
  expect(window.location.pathname).toBe('/login')
  expect(login).toHaveBeenCalledTimes(1)
  expect(refresh).toHaveBeenCalledTimes(1)
})

test('shows the wait time from Retry-After when login is rate limited', async () => {
  server.use(http.post(apiUrl('/auth/login'), () => HttpResponse.json(
    { detail: 'Çok fazla giriş denemesi.' },
    { status: 429, headers: { 'Retry-After': '30' } },
  )))
  const visitor = userEvent.setup()
  disposeApp = renderApp('/login')

  await visitor.type(await screen.findByLabelText('E-posta'), 'deniz@example.com')
  await visitor.type(screen.getByLabelText('Parola'), 'ornek-parola')
  await visitor.click(screen.getByRole('button', { name: 'Giriş yap' }))

  expect(await screen.findByRole('alert')).toHaveTextContent(
    'Çok fazla giriş denemesi. Yeniden denemeden önce 30 saniye bekleyin.',
  )
})
