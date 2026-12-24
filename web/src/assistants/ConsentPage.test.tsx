import { act, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import type { AuthorizationRequest } from '../api/assistants'
import { writeCachedUser } from '../auth/AuthProvider'
import { todayInTimeZone } from '../lib/date'
import { apiUrl, defaultSettings, defaultTimerHandlers, tokens, user } from '../test/fixtures'
import { renderApp } from '../test/renderApp'
import { leaveTo } from './consentLink'
import { READ_SCOPE_DESCRIPTION, WRITE_SCOPE_DESCRIPTION } from './scopeCopy'

vi.mock('./consentLink', async (importOriginal) => {
  const original = await importOriginal<typeof import('./consentLink')>()
  return {
    ...original,
    leaveTo: vi.fn(),
  }
})

const VALID_ID = 'AbC-_123456789012345xy'
const today = todayInTimeZone(defaultSettings.timeZone)

const consentRequest: AuthorizationRequest = {
  clientName: 'Claude',
  clientHost: 'claude.ai',
  redirectHost: 'claude.ai',
  loopback: false,
  requestedScopes: ['read'],
  unavailableScopes: [],
  expiresAt: '2026-12-15T12:00:00Z',
}

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  window.localStorage.clear()
  server.resetHandlers()
  vi.clearAllMocks()
})
afterAll(() => server.close())

test.each([
  '/oauth/consent',
  '/oauth/consent?request=',
  '/oauth/consent?request=too-short',
  '/oauth/consent?request=https://evil.example/cb',
  '/oauth/consent?request=../tasks',
])('should_showInvalidLinkWithoutCallingApi_when_requestIdIsBad_%s', async (path) => {
  const describeSpy = vi.fn(() => HttpResponse.json(consentRequest))
  server.use(
    http.post(apiUrl('/auth/refresh'), () => HttpResponse.json({}, { status: 401 })),
    http.get(apiUrl('/oauth/requests/:id'), describeSpy),
  )

  disposeApp = renderApp(path)

  expect(await screen.findByRole('heading', { name: 'Bu bağlantı geçersiz' })).toBeVisible()
  expect(window.location.pathname).toBe('/oauth/consent')
  expect(describeSpy).not.toHaveBeenCalled()
})

test('should_redirectSignedOutUserWithOnlyRequestIdAndReturnAfterSignIn', async () => {
  server.use(
    http.post(apiUrl('/auth/refresh'), () => HttpResponse.json({}, { status: 401 })),
    http.post(apiUrl('/auth/login'), () => HttpResponse.json(tokens)),
    http.get(apiUrl(`/oauth/requests/${VALID_ID}`), () => HttpResponse.json(consentRequest)),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp(`/oauth/consent?request=${VALID_ID}`)

  expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeVisible()
  expect(window.location.pathname + window.location.search).toBe(`/login?consent=${VALID_ID}`)

  await visitor.type(screen.getByLabelText('E-posta'), user.email)
  await visitor.type(screen.getByLabelText('Parola'), 'secret-password')
  await visitor.click(screen.getByRole('button', { name: 'Giriş yap' }))

  expect(await screen.findByRole('heading', { name: 'Claude hesabına erişmek istiyor' })).toBeVisible()
  expect(window.location.pathname + window.location.search).toBe(`/oauth/consent?request=${VALID_ID}`)
})

test('should_ignoreMalformedConsentQueryOnLoginReturn_when_signedIn', async () => {
  server.use(
    http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
    http.get(apiUrl(`/day-plans/${today}`), () => HttpResponse.json({ date: today, taskIds: [] })),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    ...defaultTimerHandlers(),
  )

  disposeApp = renderApp('/login?consent=https://evil.example')

  expect(await screen.findByRole('heading', { name: 'Bugün' })).toBeVisible()
  expect(window.location.pathname).toBe('/')
})

test('should_waitForOnlineSession_when_bootedWithOfflineCachedIdentity', async () => {
  writeCachedUser(user)
  let online = false
  const describeSpy = vi.fn(() => HttpResponse.json(consentRequest))

  server.use(
    http.post(apiUrl('/auth/refresh'), () => (
      online ? HttpResponse.json(tokens) : HttpResponse.error()
    )),
    http.get(apiUrl(`/oauth/requests/${VALID_ID}`), describeSpy),
  )

  disposeApp = renderApp(`/oauth/consent?request=${VALID_ID}`)

  expect(await screen.findByText('Bağlantı bekleniyor')).toBeVisible()
  expect(describeSpy).not.toHaveBeenCalled()
  expect(screen.queryByRole('button', { name: 'İzin ver' })).toBeNull()

  online = true
  window.dispatchEvent(new Event('online'))

  expect(await screen.findByRole('heading', { name: 'Claude hesabına erişmek istiyor' })).toBeVisible()
  expect(describeSpy).toHaveBeenCalledTimes(1)
})

test('should_retryOfflineCachedSessionWithButton_when_onlineEventWillNotFire', async () => {
  writeCachedUser(user)
  let online = false
  const describeSpy = vi.fn(() => HttpResponse.json(consentRequest))

  server.use(
    http.post(apiUrl('/auth/refresh'), () => (
      online ? HttpResponse.json(tokens) : HttpResponse.error()
    )),
    http.get(apiUrl(`/oauth/requests/${VALID_ID}`), describeSpy),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp(`/oauth/consent?request=${VALID_ID}`)

  expect(await screen.findByText('Bağlantı bekleniyor')).toBeVisible()
  const retryButton = screen.getByRole('button', { name: 'Tekrar dene' })
  expect(describeSpy).not.toHaveBeenCalled()

  online = true
  await visitor.click(retryButton)

  expect(await screen.findByRole('heading', { name: 'Claude hesabına erişmek istiyor' })).toBeVisible()
  expect(describeSpy).toHaveBeenCalledTimes(1)
})

test('should_approveWithReadScopeAndAssignRedirectTo_when_userApproves', async () => {
  let approvedBody: unknown
  const approveSpy = vi.fn(async ({ request }: { request: Request }) => {
    approvedBody = await request.json()
    return HttpResponse.json({ redirectTo: 'https://claude.ai/oauth/callback?code=abc&iss=https%3A%2F%2Ffocusflow.example' })
  })

  server.use(
    http.get(apiUrl(`/oauth/requests/${VALID_ID}`), () =>
      HttpResponse.json({ ...consentRequest, clientName: 'Claude Code', loopback: true, redirectHost: 'localhost' }),
    ),
    http.post(apiUrl(`/oauth/requests/${VALID_ID}/approve`), approveSpy),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp(`/oauth/consent?request=${VALID_ID}`)

  expect(await screen.findByRole('heading', { name: 'Claude Code hesabına erişmek istiyor' })).toBeVisible()
  expect(screen.getByText(/localhost/)).toBeVisible()
  expect(screen.getByText(`${user.email} olarak giriş yaptın`)).toBeVisible()
  expect(screen.getByRole('note')).toHaveTextContent('Bu bilgisayardaki bir uygulama (Claude Code) erişim alacak.')

  const scopeCheckbox = screen.getByRole('checkbox', {
    name: READ_SCOPE_DESCRIPTION,
  })
  expect(screen.getByRole('checkbox', { name: WRITE_SCOPE_DESCRIPTION })).not.toBeChecked()
  expect(scopeCheckbox).toBeChecked()
  expect(scopeCheckbox).toBeDisabled()
  expect(READ_SCOPE_DESCRIPTION).toBe(
    'Görevlerini (notlar ve kontrol listeleri dahil), projelerini, kilometre taşlarını ve tahminlerini, deney koşularını, etiketlerini, oturumlarını (notlarıyla), zamanlayıcının durumunu, bugünü ve haftalık özetini okuyabilir. Bağlantılar paylaşılmaz. Bu izin hiçbir şeyi değiştirmez.',
  )

  await visitor.click(screen.getByRole('button', { name: 'İzin ver' }))

  await waitFor(() => {
    expect(leaveTo).toHaveBeenCalledWith(
      'https://claude.ai/oauth/callback?code=abc&iss=https%3A%2F%2Ffocusflow.example',
    )
  })
  expect(approvedBody).toEqual({ scopes: ['read'] })
  expect(approveSpy).toHaveBeenCalledTimes(1)
})

test('should_approveTaskWrites_when_userTicksThem', async () => {
  let approvedBody: unknown
  server.use(
    http.get(apiUrl(`/oauth/requests/${VALID_ID}`), () => HttpResponse.json(consentRequest)),
    http.post(apiUrl(`/oauth/requests/${VALID_ID}/approve`), async ({ request }) => {
      approvedBody = await request.json()
      return HttpResponse.json({ redirectTo: 'https://claude.ai/oauth/callback?code=write-ok' })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp(`/oauth/consent?request=${VALID_ID}`)

  await visitor.click(await screen.findByRole('checkbox', { name: WRITE_SCOPE_DESCRIPTION }))
  await visitor.click(screen.getByRole('button', { name: 'İzin ver' }))

  await waitFor(() => {
    expect(leaveTo).toHaveBeenCalledWith('https://claude.ai/oauth/callback?code=write-ok')
  })
  expect(approvedBody).toEqual({ scopes: ['read', 'tasks:write'] })
})

test('should_denyAndAssignRedirectTo_when_userDenies', async () => {
  const denySpy = vi.fn(() =>
    HttpResponse.json({ redirectTo: 'https://claude.ai/oauth/callback?error=access_denied' }),
  )

  server.use(
    http.get(apiUrl(`/oauth/requests/${VALID_ID}`), () => HttpResponse.json(consentRequest)),
    http.post(apiUrl(`/oauth/requests/${VALID_ID}/deny`), denySpy),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp(`/oauth/consent?request=${VALID_ID}`)

  await screen.findByRole('heading', { name: 'Claude hesabına erişmek istiyor' })
  await visitor.click(screen.getByRole('button', { name: 'Reddet' }))

  await waitFor(() => {
    expect(leaveTo).toHaveBeenCalledWith('https://claude.ai/oauth/callback?error=access_denied')
  })
  expect(denySpy).toHaveBeenCalledTimes(1)
})

test('should_showExpiredMessageAndTodayLink_when_requestIs404', async () => {
  server.use(
    http.get(apiUrl(`/oauth/requests/${VALID_ID}`), () =>
      HttpResponse.json(
        { status: 404, title: 'Not Found', detail: 'No such authorization request' },
        { status: 404, headers: { 'Content-Type': 'application/problem+json' } },
      ),
    ),
  )

  disposeApp = renderApp(`/oauth/consent?request=${VALID_ID}`)

  expect(await screen.findByRole('alert')).toHaveTextContent(/süresi doldu.*başka bir hesaba ait/i)
  expect(screen.getByRole('link', { name: "Bugün'e dön" })).toHaveAttribute('href', '/')
  expect(screen.queryByRole('button', { name: 'İzin ver' })).toBeNull()
})

test('should_showExpiredMessageAndTodayLink_when_approveReturns404', async () => {
  server.use(
    http.get(apiUrl(`/oauth/requests/${VALID_ID}`), () => HttpResponse.json(consentRequest)),
    http.post(apiUrl(`/oauth/requests/${VALID_ID}/approve`), () =>
      HttpResponse.json(
        { status: 404, title: 'Not Found', detail: 'No such authorization request' },
        { status: 404, headers: { 'Content-Type': 'application/problem+json' } },
      ),
    ),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp(`/oauth/consent?request=${VALID_ID}`)

  await screen.findByRole('heading', { name: 'Claude hesabına erişmek istiyor' })
  await visitor.click(screen.getByRole('button', { name: 'İzin ver' }))

  expect(await screen.findByRole('alert')).toHaveTextContent(/süresi doldu/i)
  expect(screen.getByRole('link', { name: "Bugün'e dön" })).toHaveAttribute('href', '/')
  expect(leaveTo).not.toHaveBeenCalled()
})

test('should_ignoreConcurrentApproveAndDenyClicksInSameFrame_and_allowRetryAfterServerError', async () => {
  let attempt = 0
  let releaseFirstApprove: (() => void) | undefined
  const approveSpy = vi.fn(async () => {
    attempt += 1
    if (attempt === 1) {
      await new Promise<void>((resolve) => {
        releaseFirstApprove = resolve
      })
      return HttpResponse.json(
        { status: 500, title: 'Internal Server Error', detail: 'Geçici hata' },
        { status: 500, headers: { 'Content-Type': 'application/problem+json' } },
      )
    }
    return HttpResponse.json({ redirectTo: 'https://claude.ai/oauth/callback?code=retry-ok' })
  })
  const denySpy = vi.fn(() =>
    HttpResponse.json({ redirectTo: 'https://claude.ai/oauth/callback?error=access_denied' }),
  )

  server.use(
    http.get(apiUrl(`/oauth/requests/${VALID_ID}`), () => HttpResponse.json(consentRequest)),
    http.post(apiUrl(`/oauth/requests/${VALID_ID}/approve`), approveSpy),
    http.post(apiUrl(`/oauth/requests/${VALID_ID}/deny`), denySpy),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp(`/oauth/consent?request=${VALID_ID}`)

  await screen.findByRole('heading', { name: 'Claude hesabına erişmek istiyor' })
  const approveButton = screen.getByRole('button', { name: 'İzin ver' })
  const denyButton = screen.getByRole('button', { name: 'Reddet' })

  act(() => {
    approveButton.click()
    denyButton.click()
  })

  await waitFor(() => expect(approveSpy).toHaveBeenCalledTimes(1))
  expect(denySpy).not.toHaveBeenCalled()

  releaseFirstApprove?.()
  expect(await screen.findByRole('alert')).toHaveTextContent('Geçici hata')

  await visitor.click(screen.getByRole('button', { name: 'İzin ver' }))
  await waitFor(() => {
    expect(leaveTo).toHaveBeenCalledWith('https://claude.ai/oauth/callback?code=retry-ok')
  })
  expect(approveSpy).toHaveBeenCalledTimes(2)
})

test('should_sendOnlyReadScope_when_requestIncludesOfflineAccess', async () => {
  let approvedBody: unknown
  server.use(
    http.get(apiUrl(`/oauth/requests/${VALID_ID}`), () =>
      HttpResponse.json({ ...consentRequest, requestedScopes: ['read', 'offline_access'] }),
    ),
    http.post(apiUrl(`/oauth/requests/${VALID_ID}/approve`), async ({ request }) => {
      approvedBody = await request.json()
      return HttpResponse.json({ redirectTo: 'https://claude.ai/oauth/callback?code=offline-ok' })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp(`/oauth/consent?request=${VALID_ID}`)

  await screen.findByRole('heading', { name: 'Claude hesabına erişmek istiyor' })
  await visitor.click(screen.getByRole('button', { name: 'İzin ver' }))

  await waitFor(() => {
    expect(leaveTo).toHaveBeenCalledWith('https://claude.ai/oauth/callback?code=offline-ok')
  })
  expect(approvedBody).toEqual({ scopes: ['read'] })
})

test('should_showUnsupportedScopeAlertAndOnlyOfferDeny_when_requestedScopesHasUnsupportedScope', async () => {
  const approveSpy = vi.fn(() =>
    HttpResponse.json({ redirectTo: 'https://claude.ai/oauth/callback?code=should-not-run' }),
  )
  const denySpy = vi.fn(() =>
    HttpResponse.json({ redirectTo: 'https://claude.ai/oauth/callback?error=access_denied' }),
  )

  server.use(
    http.get(apiUrl(`/oauth/requests/${VALID_ID}`), () =>
      HttpResponse.json({ ...consentRequest, requestedScopes: ['read', 'write'] }),
    ),
    http.post(apiUrl(`/oauth/requests/${VALID_ID}/approve`), approveSpy),
    http.post(apiUrl(`/oauth/requests/${VALID_ID}/deny`), denySpy),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp(`/oauth/consent?request=${VALID_ID}`)

  expect(await screen.findByRole('alert')).toHaveTextContent('Bu uygulama desteklenmeyen bir izin istiyor')
  expect(screen.queryByRole('button', { name: 'İzin ver' })).toBeNull()
  expect(screen.queryByRole('checkbox')).toBeNull()

  await visitor.click(screen.getByRole('button', { name: 'Reddet' }))
  await waitFor(() => {
    expect(leaveTo).toHaveBeenCalledWith('https://claude.ai/oauth/callback?error=access_denied')
  })
  expect(denySpy).toHaveBeenCalledTimes(1)
  expect(approveSpy).not.toHaveBeenCalled()
})
