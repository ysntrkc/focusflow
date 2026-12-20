import { useQuery } from '@tanstack/react-query'
import { useRef, useState, type ReactNode } from 'react'
import { Link, Navigate, useSearchParams } from 'react-router'
import {
  approveAuthorizationRequest,
  denyAuthorizationRequest,
  getAuthorizationRequest,
} from '../api/assistants'
import { ApiError, getErrorMessage } from '../api/client'
import { useAuth } from '../auth/AuthProvider'
import { Button } from '../ui/Button'
import { isConsentId, leaveTo, loginPathFor } from './consentLink'
import { READ_SCOPE_DESCRIPTION } from './scopeCopy'
import { useOnline } from './useOnline'

const SUPPORTED_REQUESTED_SCOPES = new Set(['read', 'offline_access'])

const UNSUPPORTED_SCOPE_MESSAGE = 'Bu uygulama desteklenmeyen bir izin istiyor'

const EXPIRED_MESSAGE =
  'Bu yetkilendirme isteğinin süresi doldu, daha önce kullanıldı veya başka bir hesaba ait. Asistanından yeniden başlat.'

function ConsentShell({ children }: { children: ReactNode }) {
  return (
    <main className="mx-auto max-w-md px-5 py-12">
      <div className="panel space-y-6">
        <p className="text-[1rem] font-semibold text-ink">FocusFlow</p>
        {children}
      </div>
    </main>
  )
}

function ConsentRequestView({
  id,
  userEmail,
  hasOnlineSession,
  retrySession,
}: {
  id: string
  userEmail: string
  hasOnlineSession: boolean
  retrySession: () => Promise<void>
}) {
  const online = useOnline()
  const canTalkToServer = hasOnlineSession && online
  const [expiredOnAction, setExpiredOnAction] = useState(false)
  const [busy, setBusy] = useState(false)
  const [retryingSession, setRetryingSession] = useState(false)
  const [actionError, setActionError] = useState('')
  const submittingRef = useRef(false)

  async function handleRetrySession() {
    if (retryingSession) return
    setRetryingSession(true)
    try {
      await retrySession()
    } finally {
      setRetryingSession(false)
    }
  }

  const requestQuery = useQuery({
    queryKey: ['oauth-request', id],
    queryFn: ({ signal }) => getAuthorizationRequest(id, signal),
    enabled: canTalkToServer && !expiredOnAction,
    retry: false,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    gcTime: 0,
  })

  const isExpired = expiredOnAction
    || (requestQuery.error instanceof ApiError && requestQuery.error.status === 404)

  if (isExpired) {
    return (
      <ConsentShell>
        <div className="space-y-4">
          <h1>İstek artık geçerli değil</h1>
          <p role="alert" className="muted">{EXPIRED_MESSAGE}</p>
          <p className="text-[0.875rem]">
            <Link to="/">Bugün&apos;e dön</Link>
          </p>
        </div>
      </ConsentShell>
    )
  }

  if (!requestQuery.data && !canTalkToServer) {
    return (
      <ConsentShell>
        <div className="space-y-4">
          <p role="status" className="muted">Bağlantı bekleniyor</p>
          <div>
            <Button disabled={retryingSession} onClick={() => { void handleRetrySession() }}>
              Tekrar dene
            </Button>
          </div>
        </div>
      </ConsentShell>
    )
  }

  if (requestQuery.isPending) {
    return (
      <ConsentShell>
        <p role="status" className="muted">İstek yükleniyor…</p>
      </ConsentShell>
    )
  }

  if (requestQuery.isError) {
    return (
      <ConsentShell>
        <div className="space-y-4">
          <p role="alert" className="error">
            {getErrorMessage(requestQuery.error, 'Yetkilendirme isteği yüklenemedi. Tekrar dene.')}
          </p>
          <div className="flex flex-wrap items-center gap-3">
            <Button onClick={() => { void requestQuery.refetch() }}>Tekrar dene</Button>
            <Link className="text-[0.875rem]" to="/">Bugün&apos;e dön</Link>
          </div>
        </div>
      </ConsentShell>
    )
  }

  const request = requestQuery.data
  const hasUnsupportedScopes = request.requestedScopes.some(
    (scope) => !SUPPORTED_REQUESTED_SCOPES.has(scope),
  )

  async function handleDecision(approve: boolean) {
    if (submittingRef.current || busy || !canTalkToServer) return
    if (approve && hasUnsupportedScopes) return
    submittingRef.current = true
    setBusy(true)
    setActionError('')
    try {
      const redirectTo = approve
        ? await approveAuthorizationRequest(id, ['read'])
        : await denyAuthorizationRequest(id)
      leaveTo(redirectTo)
    } catch (error) {
      if (error instanceof ApiError && error.status === 404) {
        setExpiredOnAction(true)
        return
      }
      submittingRef.current = false
      setActionError(getErrorMessage(error, 'İşlem tamamlanamadı. Tekrar dene.'))
      setBusy(false)
    }
  }

  return (
    <ConsentShell>
      <div className="space-y-2">
        <h1>{request.clientName} hesabına erişmek istiyor</h1>
        <p className="muted">
          Onayladıktan sonra <span className="font-semibold text-ink">{request.redirectHost}</span> adresine döneceksin.
        </p>
        <p className="muted">{userEmail} olarak giriş yaptın</p>
      </div>

      {request.loopback && (
        <p role="note" className="rounded-[8px] border border-line bg-ground px-3 py-2 text-[0.875rem] text-ink">
          Bu bilgisayardaki bir uygulama ({request.clientName}) erişim alacak.
        </p>
      )}

      {hasUnsupportedScopes ? (
        <p role="alert" className="error">{UNSUPPORTED_SCOPE_MESSAGE}</p>
      ) : (
        <fieldset className="space-y-2">
          <legend className="text-[0.875rem] font-semibold text-ink">Erişim izni</legend>
          <label className="flex items-start gap-3 border-y border-line py-3 font-normal text-ink">
            <input
              type="checkbox"
              checked
              disabled
              className="mt-1 h-4 w-4 shrink-0"
            />
            <span>{READ_SCOPE_DESCRIPTION}</span>
          </label>
        </fieldset>
      )}

      {!canTalkToServer && (
        <div className="space-y-2">
          <p role="status" className="muted">Bağlantı bekleniyor</p>
          {!hasOnlineSession && (
            <Button disabled={retryingSession} onClick={() => { void handleRetrySession() }}>
              Tekrar dene
            </Button>
          )}
        </div>
      )}

      {actionError && (
        <p role="alert" className="error">{actionError}</p>
      )}

      <div className="flex flex-wrap gap-3">
        <Button
          variant="secondary"
          disabled={!canTalkToServer || busy}
          onClick={() => { void handleDecision(false) }}
        >
          Reddet
        </Button>
        {!hasUnsupportedScopes && (
          <Button
            variant="primary"
            className="flex-1"
            disabled={!canTalkToServer || busy}
            onClick={() => { void handleDecision(true) }}
          >
            İzin ver
          </Button>
        )}
      </div>
    </ConsentShell>
  )
}

export function ConsentPage() {
  const [params] = useSearchParams()
  const { user, hasOnlineSession, retrySession } = useAuth()
  const id = params.get('request')

  if (!isConsentId(id)) {
    return (
      <ConsentShell>
        <div className="space-y-4">
          <h1>Bu bağlantı geçersiz</h1>
          <p role="alert" className="muted">
            Yetkilendirme bağlantısı eksik veya bozuk. Asistanından bağlantıyı yeniden başlat.
          </p>
          <p className="text-[0.875rem]">
            <Link to="/">Bugün&apos;e dön</Link>
          </p>
        </div>
      </ConsentShell>
    )
  }

  if (!user) {
    return <Navigate to={loginPathFor(id)} replace />
  }

  return (
    <ConsentRequestView
      key={id}
      id={id}
      userEmail={user.email}
      hasOnlineSession={hasOnlineSession}
      retrySession={retrySession}
    />
  )
}
