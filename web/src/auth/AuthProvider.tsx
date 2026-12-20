import { useQueryClient } from '@tanstack/react-query'
import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from 'react'
import {
  apiRequest,
  hasAccessToken,
  isTransientRefreshFailure,
  logoutSession,
  onSignOut,
  refreshSession,
  saveNativeRefreshToken,
  setAccessToken,
  setOfflineSessionUser,
} from '../api/client'
import type { TokenPairResponse, UserResponse } from '../api/schema'
import { cancelCaptureQueueFlushes } from '../capture/captureQueue'
import { idleReset, onSystemWake, onTimerEnded, onWindowFocus } from '../native'
import { resetClockOffset } from '../timer/clock'
import { cancelOfflineTimerSyncs } from '../timer/offline'
import { t } from '../i18n'

export const CACHED_USER_STORAGE_KEY = 'focusflow.cachedUser'

type Credentials = { email: string; password: string }
type Registration = Credentials & { inviteCode: string; displayName: string }

interface AuthContextValue {
  user: UserResponse | null
  hasOnlineSession: boolean
  isLoading: boolean
  signIn: (credentials: Credentials) => Promise<void>
  register: (registration: Registration) => Promise<void>
  signOut: () => Promise<void>
  retrySession: () => Promise<void>
}

const AuthContext = createContext<AuthContextValue | null>(null)

export function readCachedUser(): UserResponse | null {
  try {
    const raw = window.localStorage.getItem(CACHED_USER_STORAGE_KEY)
    if (!raw) return null
    const parsed: unknown = JSON.parse(raw)
    if (
      typeof parsed === 'object'
      && parsed !== null
      && typeof (parsed as Record<string, unknown>).id === 'string'
      && typeof (parsed as Record<string, unknown>).email === 'string'
      && typeof (parsed as Record<string, unknown>).displayName === 'string'
      && ((parsed as Record<string, unknown>).role === 'USER'
        || (parsed as Record<string, unknown>).role === 'ADMIN')
    ) {
      return parsed as UserResponse
    }
    return null
  } catch {
    return null
  }
}

export function writeCachedUser(user: UserResponse): void {
  try {
    window.localStorage.setItem(CACHED_USER_STORAGE_KEY, JSON.stringify(user))
  } catch {
    // Ignore storage quota errors.
  }
}

export function clearCachedUser(): void {
  try {
    window.localStorage.removeItem(CACHED_USER_STORAGE_KEY)
  } catch {
    // Ignore storage errors.
  }
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient()
  const [user, setUser] = useState<UserResponse | null>(null)
  const [hasOnlineSession, setHasOnlineSession] = useState(false)
  const [isLoading, setIsLoading] = useState(true)
  const mountedRef = useRef(true)

  useEffect(() => {
    mountedRef.current = true
    return () => {
      mountedRef.current = false
    }
  }, [])

  useEffect(() => {
    let active = true
    const unsubscribe = onSignOut(() => {
      clearCachedUser()
      cancelCaptureQueueFlushes()
      cancelOfflineTimerSyncs()
      resetClockOffset()
      void idleReset().catch(() => undefined)
      queryClient.clear()
      setHasOnlineSession(false)
      setUser(null)
    })

    void refreshSession()
      .then(({ user: refreshedUser }) => {
        writeCachedUser(refreshedUser)
        if (active) {
          setHasOnlineSession(true)
          setUser(refreshedUser)
        }
      })
      .catch((error: unknown) => {
        if (isTransientRefreshFailure(error)) {
          const cached = readCachedUser()
          if (cached) {
            setOfflineSessionUser(cached.id)
            if (active) {
              setHasOnlineSession(false)
              setUser(cached)
            }
            return
          }
        }
        clearCachedUser()
        if (active) {
          setHasOnlineSession(false)
          setUser(null)
        }
      })
      .finally(() => {
        if (active) setIsLoading(false)
      })

    return () => {
      active = false
      unsubscribe()
    }
  }, [queryClient])

  const retrySession = useCallback(async () => {
    if (hasAccessToken()) {
      if (mountedRef.current) setHasOnlineSession(true)
      return
    }
    try {
      const { user: refreshedUser } = await refreshSession()
      writeCachedUser(refreshedUser)
      if (mountedRef.current) {
        setHasOnlineSession(true)
        setUser(refreshedUser)
      }
    } catch {
      // Keep cached identity on transient network failures; non-network errors end the session via onSignOut.
    }
  }, [])

  // If the app booted offline with a cached profile, acquire a fresh token once online or wake returns.
  useEffect(() => {
    if (!user) return

    function handleReconnect() {
      void retrySession()
    }

    window.addEventListener('online', handleReconnect)
    const unsubscribeFocus = onWindowFocus(handleReconnect)
    const unsubscribeWake = onSystemWake(handleReconnect)
    const unsubscribeTimerEnded = onTimerEnded(handleReconnect)
    return () => {
      window.removeEventListener('online', handleReconnect)
      unsubscribeFocus()
      unsubscribeWake()
      unsubscribeTimerEnded()
    }
  }, [user, retrySession])

  async function signIn(credentials: Credentials) {
    cancelCaptureQueueFlushes()
    cancelOfflineTimerSyncs()
    const tokens = await apiRequest<TokenPairResponse>('/auth/login', {
      method: 'POST',
      body: credentials,
    })
    await saveNativeRefreshToken(tokens)
    queryClient.clear()
    setAccessToken(tokens.accessToken, tokens.expiresIn, tokens.user.id)
    writeCachedUser(tokens.user)
    setHasOnlineSession(true)
    setUser(tokens.user)
  }

  async function register(registration: Registration) {
    cancelCaptureQueueFlushes()
    cancelOfflineTimerSyncs()
    const tokens = await apiRequest<TokenPairResponse>('/auth/register', {
      method: 'POST',
      body: registration,
    })
    await saveNativeRefreshToken(tokens)
    queryClient.clear()
    setAccessToken(tokens.accessToken, tokens.expiresIn, tokens.user.id)
    writeCachedUser(tokens.user)
    setHasOnlineSession(true)
    setUser(tokens.user)
  }

  const signOut = useCallback(async () => {
    cancelCaptureQueueFlushes()
    cancelOfflineTimerSyncs()
    clearCachedUser()
    await logoutSession()
  }, [])

  return (
    <AuthContext.Provider value={{ user, hasOnlineSession, isLoading, signIn, register, signOut, retrySession }}>
      {children}
    </AuthContext.Provider>
  )
}

export function SessionLoading() {
  return (
    <main className="mx-auto max-w-lg px-5 py-12">
      <p role="status" className="muted">{t('common.checkingSession')}</p>
    </main>
  )
}

export function useAuth() {
  const auth = useContext(AuthContext)
  if (!auth) throw new Error('useAuth, AuthProvider içinde kullanılmalıdır.')
  return auth
}
