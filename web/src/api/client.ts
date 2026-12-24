import {
  getApiOrigin,
  isNativeApp,
  secretDelete,
  secretGet,
  secretSet,
} from '../native'
import type { ProblemDetail, TokenPairResponse } from './schema'
import { getLocale, t } from '../i18n'

type RequestOptions = Omit<RequestInit, 'body'> & { body?: object }

const authPaths = new Set(['/auth/login', '/auth/register', '/auth/refresh', '/auth/logout'])
const STALE_TOKEN_SKEW_MS = 5_000
const REFRESH_LOCK_NAME = 'ff-refresh'
let session = {
  accessToken: null as string | null,
  expiresAt: null as number | null,
  userId: null as string | null,
  refreshCount: 0,
}
let refreshInFlight: Promise<TokenPairResponse> | undefined
let logoutInFlight: Promise<void> | undefined
let refreshLockQueue: Promise<void> = Promise.resolve()
let signOutListener: (() => void) | undefined
const apiSuccessListeners = new Set<(path: string) => void>()

function withRefreshLock<T>(fn: () => Promise<T>): Promise<T> {
  const locks = typeof navigator !== 'undefined' ? navigator.locks : undefined
  if (locks && typeof locks.request === 'function') {
    return locks.request(REFRESH_LOCK_NAME, fn)
  }
  const previous = refreshLockQueue
  let release!: () => void
  refreshLockQueue = new Promise<void>((resolve) => {
    release = resolve
  })
  return previous.then(fn).finally(() => {
    release()
  })
}

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly problem: ProblemDetail,
    readonly retryAfter: string | null = null,
    readonly fatalSessionError: boolean = false,
  ) {
    super(problem.detail || problem.title || t('common.requestFailed'))
    this.name = 'ApiError'
  }
}

export function isNetworkFailure(error: unknown): boolean {
  if (error instanceof ApiError) return false
  return true
}

export function shouldEndSessionOnRefreshError(error: unknown): boolean {
  if (!(error instanceof ApiError)) return false
  if (error.fatalSessionError) return true
  return error.status === 401 || error.status === 403
}

export function isTransientRefreshFailure(error: unknown): boolean {
  if (isNetworkFailure(error)) return true
  return error instanceof ApiError && !error.fatalSessionError && (error.status === 429 || error.status >= 500)
}

export function onApiSuccess(listener: (path: string) => void) {
  apiSuccessListeners.add(listener)
  return () => {
    apiSuccessListeners.delete(listener)
  }
}

function notifyApiSuccess(path: string) {
  for (const listener of apiSuccessListeners) {
    listener(path)
  }
}

export function setOfflineSessionUser(userId: string) {
  if (session.accessToken !== null) return
  session = {
    accessToken: null,
    expiresAt: null,
    userId,
    refreshCount: 0,
  }
}

export function hasAccessToken(): boolean {
  return session.accessToken !== null
}

export function getErrorMessage(error: unknown, fallback: string) {
  return error instanceof ApiError ? error.message : fallback
}

export function setAccessToken(
  accessToken: string | null,
  expiresInSeconds?: number,
  userId?: string | null,
) {
  session = {
    accessToken,
    expiresAt: accessToken && typeof expiresInSeconds === 'number'
      ? Date.now() + expiresInSeconds * 1000
      : null,
    userId: accessToken ? (userId ?? null) : null,
    refreshCount: 0,
  }
  refreshInFlight = undefined
}

export function isAccessTokenStale(): boolean {
  return session.expiresAt !== null && Date.now() >= session.expiresAt - STALE_TOKEN_SKEW_MS
}

export function onSignOut(listener: () => void) {
  signOutListener = listener
  return () => {
    if (signOutListener === listener) signOutListener = undefined
  }
}

function endSession({ deleteSecret = true }: { deleteSecret?: boolean } = {}) {
  setAccessToken(null)
  if (deleteSecret && isNativeApp()) {
    void secretDelete().catch(() => undefined)
  }
  signOutListener?.()
}

function send(path: string, { body, ...options }: RequestOptions, token: string | null) {
  const native = isNativeApp()
  const headers = new Headers(options.headers)
  if (token) headers.set('Authorization', `Bearer ${token}`)
  if (body !== undefined) headers.set('Content-Type', 'application/json')
  // The server writes the week Markdown and a few other texts in this language (design §6.7).
  headers.set('X-Interface-Language', getLocale())
  if (native && authPaths.has(path)) {
    headers.set('X-Refresh-Transport', 'body')
  }

  return fetch(new URL(`/api/v1${path}`, getApiOrigin()), {
    ...options,
    headers,
    credentials: native ? 'omit' : 'same-origin',
    body: body === undefined ? undefined : JSON.stringify(body),
  })
}

export async function revokeTokenBestEffort(accessToken: string, refreshToken?: string | null): Promise<void> {
  try {
    await send(
      '/auth/logout',
      {
        method: 'POST',
        ...(refreshToken ? { body: { refreshToken } } : {}),
      },
      accessToken,
    )
  } catch {
    // Ignore cleanup errors when revoking an uncommitted native session.
  }
}

export async function saveNativeRefreshToken(tokens: TokenPairResponse): Promise<void> {
  if (!isNativeApp()) return

  if (!tokens.refreshToken) {
    await revokeTokenBestEffort(tokens.accessToken, null)
    await secretDelete().catch(() => undefined)
    endSession({ deleteSecret: false })
    throw new ApiError(
      500,
      {
        title: 'Missing refresh token',
        detail: t('common.sessionRefreshMissing'),
      },
      null,
      true,
    )
  }

  try {
    await secretSet(tokens.refreshToken)
  } catch {
    await revokeTokenBestEffort(tokens.accessToken, tokens.refreshToken)
    await secretDelete().catch(() => undefined)
    endSession({ deleteSecret: false })
    throw new ApiError(
      500,
      {
        title: 'Secret storage error',
        detail: t('common.sessionStoreFailed'),
      },
      null,
      true,
    )
  }
}

async function readResponse<T>(response: Response): Promise<T> {
  if (!response.ok) {
    const body: unknown = await response.json().catch(() => undefined)
    const problem = body && typeof body === 'object' && !Array.isArray(body)
      ? body as ProblemDetail
      : {}
    throw new ApiError(response.status, problem, response.headers.get('Retry-After'))
  }

  if (response.status === 204) return undefined as T
  return await response.json() as T
}

export function refreshSession(): Promise<TokenPairResponse> {
  if (refreshInFlight) return refreshInFlight

  const currentSession = session
  const native = isNativeApp()
  let hadStoredSecret = false
  let secretAlreadyDeleted = false

  const pending = withRefreshLock(async () => {
    if (currentSession !== session) {
      throw new ApiError(401, { title: 'Session ended', detail: t('common.sessionEnded') })
    }

    let requestBody: { refreshToken: string } | undefined
    if (native) {
      let storedRefreshToken: string | null
      try {
        storedRefreshToken = await secretGet()
      } catch {
        throw new ApiError(401, {
          title: 'Secret storage error',
          detail: t('common.storedSessionUnreadable'),
        })
      }
      if (!storedRefreshToken) {
        throw new ApiError(401, {
          title: 'No stored session',
          detail: t('common.storedSessionMissing'),
        })
      }
      hadStoredSecret = true
      requestBody = { refreshToken: storedRefreshToken }
    }

    const response = await send(
      '/auth/refresh',
      {
        method: 'POST',
        ...(requestBody ? { body: requestBody } : {}),
      },
      currentSession.accessToken,
    )
    const tokens = await readResponse<TokenPairResponse>(response)

    const refreshedUserId = tokens.user?.id ?? null
    if (currentSession.userId !== null && refreshedUserId !== currentSession.userId) {
      throw new ApiError(401, {
        title: 'Account mismatch',
        detail: t('common.sessionAccountChanged'),
      })
    }

    if (native) {
      if (currentSession !== session) {
        throw new ApiError(401, { title: 'Session ended', detail: t('common.sessionEnded') })
      }
      if (!tokens.refreshToken) {
        await secretDelete().catch(() => undefined)
        secretAlreadyDeleted = true
        throw new ApiError(
          500,
          {
            title: 'Missing refresh token',
            detail: t('common.sessionRefreshMissing'),
          },
          null,
          true,
        )
      }
      try {
        await secretSet(tokens.refreshToken)
      } catch {
        await revokeTokenBestEffort(tokens.accessToken, tokens.refreshToken)
        await secretDelete().catch(() => undefined)
        secretAlreadyDeleted = true
        throw new ApiError(
          500,
          {
            title: 'Secret storage error',
            detail: t('common.sessionStoreFailed'),
          },
          null,
          true,
        )
      }
    }

    if (currentSession === session) {
      currentSession.accessToken = tokens.accessToken
      currentSession.expiresAt = typeof tokens.expiresIn === 'number'
        ? Date.now() + tokens.expiresIn * 1000
        : null
      if (currentSession.userId === null && refreshedUserId !== null) {
        currentSession.userId = refreshedUserId
      }
      currentSession.refreshCount += 1
    }
    return tokens
  })
    .catch((error: unknown) => {
      if (currentSession === session && shouldEndSessionOnRefreshError(error)) {
        endSession({ deleteSecret: native && hadStoredSecret && !secretAlreadyDeleted })
      }
      throw error
    })
    .finally(() => {
      if (refreshInFlight === pending) refreshInFlight = undefined
    })

  refreshInFlight = pending
  return pending
}

export function logoutSession(): Promise<void> {
  if (logoutInFlight) return logoutInFlight

  const currentSession = session
  // Let any token/cookie rotation finish before asking the server to clear the session.
  const pending = (async () => {
    await refreshInFlight?.catch(() => undefined)
    if (isNativeApp()) {
      const storedRefreshToken = await secretGet().catch(() => null)
      try {
        await apiRequest<void>('/auth/logout', {
          method: 'POST',
          ...(storedRefreshToken ? { body: { refreshToken: storedRefreshToken } } : {}),
        })
      } finally {
        await secretDelete().catch(() => undefined)
        if (currentSession === session) endSession({ deleteSecret: false })
      }
    } else {
      await apiRequest<void>('/auth/logout', { method: 'POST' })
      if (currentSession === session) endSession()
    }
  })().finally(() => { logoutInFlight = undefined })

  logoutInFlight = pending
  return pending
}

export async function fetchWithAuth(
  path: string,
  options: RequestOptions = {},
  { refreshIfStale = false }: { refreshIfStale?: boolean } = {},
): Promise<Response> {
  const currentSession = session
  if (
    refreshIfStale
    && currentSession === session
    && !logoutInFlight
    && !authPaths.has(path)
    && isAccessTokenStale()
  ) {
    try {
      await refreshSession()
    } catch {
      if (currentSession !== session) {
        return new Response(null, { status: 401 })
      }
      // Fall through so caller receives the 401 response if refresh fails.
    }
  }

  if (currentSession !== session) {
    return new Response(null, { status: 401 })
  }

  const { accessToken, refreshCount } = currentSession
  const response = await send(path, options, accessToken)

  if (response.status === 401 && currentSession === session && !logoutInFlight && !authPaths.has(path)) {
    // A late 401 can use the token from a refresh that has already finished.
    if (currentSession.refreshCount === refreshCount) {
      try {
        await refreshSession()
      } catch {
        if (currentSession === session && response.ok) {
    notifyApiSuccess(path)
  }

  return response
      }
    }

    if (currentSession === session && !logoutInFlight) {
      return send(path, options, currentSession.accessToken)
    }
  }

  if (currentSession === session && response.ok) {
    notifyApiSuccess(path)
  }

  return response
}

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const response = await fetchWithAuth(path, options)
  return readResponse<T>(response)
}
