import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import { apiUrl, tokens, user } from '../test/fixtures'
import { apiRequest, fetchWithAuth, logoutSession, onSignOut, setAccessToken } from './client'
import { setLocale } from '../i18n'
import type { UserResponse } from './schema'
import { excludeSession, getSession } from './timer'

const server = setupServer()

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  server.resetHandlers()
  setAccessToken(null)
  setLocale('tr')
})
afterAll(() => server.close())

test('attaches the bearer token and sends same-origin credentials', async () => {
  setAccessToken('initial-token')
  server.use(http.get(apiUrl('/users/me'), ({ request }) => {
    expect(request.headers.get('Authorization')).toBe('Bearer initial-token')
    expect(request.credentials).toBe('same-origin')
    return HttpResponse.json(user)
  }))

  await expect(apiRequest<UserResponse>('/users/me')).resolves.toEqual(user)
})

test('should_sendTheInterfaceLanguage_when_callingTheApi', async () => {
  const languages: (string | null)[] = []
  server.use(http.get(apiUrl('/users/me'), ({ request }) => {
    languages.push(request.headers.get('X-Interface-Language'))
    return HttpResponse.json(user)
  }))

  await apiRequest<UserResponse>('/users/me')
  setLocale('en')
  await apiRequest<UserResponse>('/users/me')

  expect(languages).toEqual(['tr', 'en'])
})

test('shares one refresh across two concurrent 401s and retries both requests', async () => {
  setAccessToken('expired-token')
  let initialRequests = 0
  let retries = 0
  let refreshes = 0
  let receivedBoth = () => {}
  const bothSent = new Promise<void>((resolve) => { receivedBoth = resolve })

  server.use(
    http.get(apiUrl('/users/me'), ({ request }) => {
      if (request.headers.get('Authorization') === 'Bearer expired-token') {
        initialRequests += 1
        if (initialRequests === 2) receivedBoth()
        return HttpResponse.json({ detail: 'Oturum süresi doldu.' }, { status: 401 })
      }
      expect(request.headers.get('Authorization')).toBe(`Bearer ${tokens.accessToken}`)
      retries += 1
      return HttpResponse.json(user)
    }),
    http.post(apiUrl('/auth/refresh'), async ({ request }) => {
      expect(await request.text()).toBe('')
      expect(request.credentials).toBe('same-origin')
      refreshes += 1
      await bothSent
      return HttpResponse.json(tokens)
    }),
  )

  await expect(Promise.all([
    apiRequest<UserResponse>('/users/me'),
    apiRequest<UserResponse>('/users/me'),
  ])).resolves.toEqual([user, user])
  expect(initialRequests).toBe(2)
  expect(refreshes).toBe(1)
  expect(retries).toBe(2)
})

test('reuses a completed refresh for a late 401 from the same session', async () => {
  setAccessToken('expired-token')
  let refreshes = 0
  let releaseSecondResponse = () => {}
  const firstRequestFinished = new Promise<void>((resolve) => { releaseSecondResponse = resolve })

  server.use(
    http.get(apiUrl('/users/me'), async ({ request }) => {
      if (request.headers.get('Authorization') === 'Bearer expired-token') {
        if (new URL(request.url).searchParams.has('late')) await firstRequestFinished
        return HttpResponse.json({ status: 401 }, { status: 401 })
      }
      return HttpResponse.json(user)
    }),
    http.post(apiUrl('/auth/refresh'), () => {
      refreshes += 1
      return HttpResponse.json(tokens)
    }),
  )

  const first = apiRequest<UserResponse>('/users/me').finally(releaseSecondResponse)
  const second = apiRequest<UserResponse>('/users/me?late')
  await expect(Promise.all([first, second])).resolves.toEqual([user, user])
  expect(refreshes).toBe(1)
})

test('clears the bearer token and notifies the sign-out listener when refresh fails', async () => {
  setAccessToken('expired-token')
  const listener = vi.fn()
  const unsubscribe = onSignOut(listener)

  server.use(
    http.get(apiUrl('/users/me'), ({ request }) => {
      const auth = request.headers.get('Authorization')
      if (auth === 'Bearer expired-token') {
        return HttpResponse.json(
          { detail: 'Oturum süresi doldu.' },
          { status: 401, headers: { 'Content-Type': 'application/problem+json' } },
        )
      }
      expect(auth).toBeNull()
      return HttpResponse.json(user)
    }),
    http.post(apiUrl('/auth/refresh'), () => HttpResponse.json({}, { status: 401 })),
  )

  try {
    await expect(apiRequest('/users/me')).rejects.toMatchObject({
      name: 'ApiError',
      status: 401,
      problem: { detail: 'Oturum süresi doldu.' },
    })
    expect(listener).toHaveBeenCalledTimes(1)
    await expect(apiRequest<UserResponse>('/users/me')).resolves.toEqual(user)
  } finally {
    unsubscribe()
  }
})

test('lets an in-flight refresh finish before sending logout with the rotated token', async () => {
  setAccessToken('expired-token')
  let markRefreshStarted = () => {}
  const refreshStarted = new Promise<void>((resolve) => { markRefreshStarted = resolve })
  let finishRefresh = () => {}
  const canFinishRefresh = new Promise<void>((resolve) => { finishRefresh = resolve })
  const logout = vi.fn(({ request }: { request: Request }) => {
    expect(request.headers.get('Authorization')).toBe(`Bearer ${tokens.accessToken}`)
    return new HttpResponse(null, { status: 204 })
  })

  server.use(
    http.get(apiUrl('/users/me'), () => HttpResponse.json({}, { status: 401 })),
    http.post(apiUrl('/auth/refresh'), async () => {
      markRefreshStarted()
      await canFinishRefresh
      return HttpResponse.json(tokens)
    }),
    http.post(apiUrl('/auth/logout'), logout),
  )

  const request = expect(apiRequest('/users/me')).rejects.toMatchObject({ status: 401 })
  await refreshStarted
  const signOut = logoutSession()
  finishRefresh()

  await Promise.all([request, signOut])
  expect(logout).toHaveBeenCalledTimes(1)
})

test('signs out locally instead of switching accounts when SSE stale refresh returns a different user id (#2)', async () => {
  setAccessToken('token-user-a', 1, 'user-a') // expiresIn 1s -> stale within 5s skew
  const signOutListener = vi.fn()
  const unsubscribe = onSignOut(signOutListener)
  const eventsSpy = vi.fn(() => new Response(null, { status: 200 }))

  server.use(
    http.post(apiUrl('/auth/refresh'), () =>
      HttpResponse.json({
        accessToken: 'token-user-b',
        expiresIn: 900,
        user: { ...user, id: 'user-b', email: 'other@example.com' },
      }),
    ),
    http.get(apiUrl('/events'), eventsSpy),
    http.get(apiUrl('/users/me'), ({ request }) => {
      expect(request.headers.get('Authorization')).toBeNull()
      return HttpResponse.json(user)
    }),
  )

  try {
    const response = await fetchWithAuth('/events', { method: 'GET' }, { refreshIfStale: true })
    expect(response.status).toBe(401)
    expect(signOutListener).toHaveBeenCalledTimes(1)
    expect(eventsSpy).not.toHaveBeenCalled()
    // Token was cleared rather than replaced with user-b's token.
    await expect(apiRequest<UserResponse>('/users/me')).resolves.toEqual(user)
  } finally {
    unsubscribe()
  }
})

test('serializes concurrent 401 and SSE refreshes across tabs using Web Locks ff-refresh so rotating cookies never collide (#4)', async () => {
  const lockCalls: string[] = []
  const lockChains = new Map<string, Promise<void>>()

  const originalLocks = navigator.locks
  Object.defineProperty(navigator, 'locks', {
    configurable: true,
    value: {
      request: async <T,>(name: string, callback: () => Promise<T>): Promise<T> => {
        lockCalls.push(name)
        const prev = lockChains.get(name) ?? Promise.resolve()
        let release!: () => void
        const current = new Promise<void>((resolve) => { release = resolve })
        lockChains.set(name, prev.then(() => current))

        await prev
        try {
          return await callback()
        } finally {
          release()
        }
      },
    },
  })

  try {
    // Load two independent client module instances to simulate two browser tabs
    // sharing navigator.locks and the same rotating refresh cookie jar.
    vi.resetModules()
    const tabA = await import('./client')
    vi.resetModules()
    const tabB = await import('./client')

    tabA.setAccessToken('tab-a-stale', 1, user.id)
    tabB.setAccessToken('tab-b-expired', 900, user.id)

    let cookieGeneration = 1
    let inFlightRefreshes = 0
    let maxConcurrentRefreshes = 0
    let refreshCount = 0

    server.use(
      http.post(apiUrl('/auth/refresh'), async () => {
        inFlightRefreshes += 1
        maxConcurrentRefreshes = Math.max(maxConcurrentRefreshes, inFlightRefreshes)
        const observedGeneration = cookieGeneration
        try {
          // Yield to expose any overlapping refresh from the second tab.
          await new Promise((resolve) => setTimeout(resolve, 20))
          if (maxConcurrentRefreshes > 1 || observedGeneration !== cookieGeneration) {
            return HttpResponse.json({ detail: 'Refresh token reuse detected' }, { status: 401 })
          }
          cookieGeneration += 1
          refreshCount += 1
          return HttpResponse.json({
            accessToken: `fresh-token-${refreshCount}`,
            expiresIn: 900,
            user,
          })
        } finally {
          inFlightRefreshes -= 1
        }
      }),
      http.get(apiUrl('/events'), ({ request }) => {
        if (request.headers.get('Authorization') === 'Bearer tab-a-stale') {
          return HttpResponse.json({}, { status: 401 })
        }
        return new Response('ok', { status: 200 })
      }),
      http.get(apiUrl('/users/me'), ({ request }) => {
        if (request.headers.get('Authorization') === 'Bearer tab-b-expired') {
          return HttpResponse.json({ detail: 'Expired' }, { status: 401 })
        }
        return HttpResponse.json(user)
      }),
    )

    const [sseResponse, meResponse] = await Promise.all([
      tabA.fetchWithAuth('/events', { method: 'GET' }, { refreshIfStale: true }),
      tabB.apiRequest<UserResponse>('/users/me'),
    ])

    expect(sseResponse.status).toBe(200)
    expect(meResponse).toEqual(user)
    expect(maxConcurrentRefreshes).toBe(1)
    expect(refreshCount).toBe(2)
    expect(lockCalls).toEqual(['ff-refresh', 'ff-refresh'])
  } finally {
    Object.defineProperty(navigator, 'locks', {
      configurable: true,
      value: originalLocks,
    })
  }
})

test('posts the excluded session range with its version', async () => {
  const range = { from: '2026-12-15T09:01:00Z', to: '2026-12-15T09:02:00Z' }
  server.use(http.post(apiUrl('/sessions/session-id/exclude'), async ({ request }) => {
    expect(request.headers.get('If-Match')).toBe('7')
    expect(await request.json()).toEqual(range)
    return new HttpResponse(null, { status: 204 })
  }))

  await expect(excludeSession('session-id', 7, range)).resolves.toBeUndefined()
})

test('gets a single session by id with version and source', async () => {
  const session = {
    id: 'session-id',
    startedAt: '2026-12-15T09:00:00Z',
    endedAt: '2026-12-15T09:05:00Z',
    outcome: 'COMPLETED',
    intent: null,
    resumeNote: null,
    returnLink: null,
    attendedUntil: null,
    overlaps: false,
    source: 'LIVE',
    focusedSeconds: 300,
    segments: [{ taskId: null, startedAt: '2026-12-15T09:00:00Z', endedAt: '2026-12-15T09:05:00Z' }],
    version: 3,
  }
  server.use(http.get(apiUrl('/sessions/session-id'), () => HttpResponse.json(session)))

  await expect(getSession('session-id')).resolves.toEqual(session)
})
