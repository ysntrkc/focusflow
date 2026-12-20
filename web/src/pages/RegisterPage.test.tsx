import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test } from 'vitest'
import { apiUrl } from '../test/fixtures'
import { renderApp } from '../test/renderApp'

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json({}, { status: 401 })),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  server.resetHandlers()
})
afterAll(() => server.close())

test('prefills the decoded invite code and replaces the history entry to clear the hash', async () => {
  let finishRefresh = () => {}
  const canFinishRefresh = new Promise<void>((resolve) => { finishRefresh = resolve })
  server.use(http.post(apiUrl('/auth/refresh'), async () => {
    await canFinishRefresh
    return HttpResponse.json({}, { status: 401 })
  }))
  const historyLength = window.history.length
  disposeApp = renderApp('/register?source=invite#code=abc%2B123')

  try {
    expect(screen.getByRole('status')).toHaveTextContent('Oturum kontrol ediliyor…')
    expect(window.location.hash).toBe('')
    expect(window.location.search).toBe('?source=invite')
    expect(window.history.length).toBe(historyLength)
  } finally {
    finishRefresh()
  }

  expect(await screen.findByLabelText('Davet kodu')).toHaveValue('abc+123')
})

test('shows server field errors and associates them with their inputs', async () => {
  server.use(http.post(apiUrl('/auth/register'), async ({ request }) => {
    expect(await request.json()).toEqual({
      inviteCode: 'davet-kodu',
      displayName: 'Deniz',
      email: 'deniz@example.com',
      password: 'uzun-bir-parola',
    })
    return HttpResponse.json({
      detail: 'Alanları kontrol edin.',
      errors: [
        { field: 'inviteCode', message: 'Davet kodunun süresi doldu.' },
        { field: 'email', message: 'Bu e-posta zaten kullanımda.' },
        { field: 'password', message: 'Daha farklı bir parola seçin.' },
      ],
    }, { status: 400, headers: { 'Content-Type': 'application/problem+json' } })
  }))
  const visitor = userEvent.setup()
  disposeApp = renderApp('/register#code=davet-kodu')

  await visitor.type(await screen.findByLabelText('Görünen ad'), 'Deniz')
  await visitor.type(screen.getByLabelText('E-posta'), 'deniz@example.com')
  await visitor.type(screen.getByLabelText('Parola'), 'uzun-bir-parola')
  await visitor.click(screen.getByRole('button', { name: 'Kayıt ol' }))

  expect(await screen.findByRole('alert')).toHaveTextContent('Alanları kontrol edin.')
  expect(screen.getByLabelText('Davet kodu')).toHaveAccessibleDescription('Davet kodunun süresi doldu.')
  expect(screen.getByLabelText('E-posta')).toHaveAccessibleDescription('Bu e-posta zaten kullanımda.')
  expect(screen.getByLabelText('Parola')).toHaveAccessibleDescription(
    'En az 12 karakter kullanın. Daha farklı bir parola seçin.',
  )
})
