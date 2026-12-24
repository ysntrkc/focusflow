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
import { READ_SCOPE_DESCRIPTION, TASKS_WRITE_SCOPE, WRITE_SCOPE_DESCRIPTION } from './scopeCopy'
import { useOnline } from './useOnline'
import { t } from '../i18n'
import { rich } from '../i18n/rich'

const SUPPORTED_REQUESTED_SCOPES = new Set(['read', 'offline_access'])

const UNSUPPORTED_SCOPE_MESSAGE = t('consent.unsupportedScope')

const EXPIRED_MESSAGE = t('consent.expired')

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
  // Off until the user ticks it: no client gets write access by asking for it.
  const [allowTaskWrites, setAllowTaskWrites] = useState(false)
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
          <h1>{t('consent.expiredTitle')}</h1>
          <p role="alert" className="muted">{EXPIRED_MESSAGE}</p>
          <p className="text-[0.875rem]">
            <Link to="/">{t('consent.backToToday')}</Link>
          </p>
        </div>
      </ConsentShell>
    )
  }

  if (!requestQuery.data && !canTalkToServer) {
    return (
      <ConsentShell>
        <div className="space-y-4">
          <p role="status" className="muted">{t('consent.waiting')}</p>
          <div>
            <Button disabled={retryingSession} onClick={() => { void handleRetrySession() }}>
              {t('common.retry')}
            </Button>
          </div>
        </div>
      </ConsentShell>
    )
  }

  if (requestQuery.isPending) {
    return (
      <ConsentShell>
        <p role="status" className="muted">{t('consent.loading')}</p>
      </ConsentShell>
    )
  }

  if (requestQuery.isError) {
    return (
      <ConsentShell>
        <div className="space-y-4">
          <p role="alert" className="error">
            {getErrorMessage(requestQuery.error, t('consent.loadFailed'))}
          </p>
          <div className="flex flex-wrap items-center gap-3">
            <Button onClick={() => { void requestQuery.refetch() }}>{t('common.retry')}</Button>
            <Link className="text-[0.875rem]" to="/">{t('consent.backToToday')}</Link>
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
        ? await approveAuthorizationRequest(id, allowTaskWrites ? ['read', TASKS_WRITE_SCOPE] : ['read'])
        : await denyAuthorizationRequest(id)
      leaveTo(redirectTo)
    } catch (error) {
      if (error instanceof ApiError && error.status === 404) {
        setExpiredOnAction(true)
        return
      }
      submittingRef.current = false
      setActionError(getErrorMessage(error, t('consent.actionFailed')))
      setBusy(false)
    }
  }

  return (
    <ConsentShell>
      <div className="space-y-2">
        <h1>{t('consent.wantsAccess', { client: request.clientName })}</h1>
        <p className="muted">
          {rich(t('consent.redirect', { host: request.redirectHost }), {
            b: (chunk) => <span className="font-semibold text-ink">{chunk}</span>,
          })}
        </p>
        <p className="muted">{t('consent.signedInAs', { email: userEmail })}</p>
      </div>

      {request.loopback && (
        <p role="note" className="rounded-[8px] border border-line bg-ground px-3 py-2 text-[0.875rem] text-ink">
          {t('consent.loopback', { client: request.clientName })}
        </p>
      )}

      {hasUnsupportedScopes ? (
        <p role="alert" className="error">{UNSUPPORTED_SCOPE_MESSAGE}</p>
      ) : (
        <fieldset className="space-y-2">
          <legend className="text-[0.875rem] font-semibold text-ink">{t('consent.permission')}</legend>
          <label className="flex items-start gap-3 border-y border-line py-3 font-normal text-ink">
            <input
              type="checkbox"
              checked
              disabled
              className="mt-1 h-4 w-4 shrink-0"
            />
            <span>{READ_SCOPE_DESCRIPTION}</span>
          </label>
          <label className="flex cursor-pointer items-start gap-3 border-b border-line pb-3 font-normal text-ink">
            <input
              type="checkbox"
              checked={allowTaskWrites}
              disabled={busy}
              onChange={(event) => setAllowTaskWrites(event.target.checked)}
              className="mt-1 h-4 w-4 shrink-0 cursor-pointer"
            />
            <span>{WRITE_SCOPE_DESCRIPTION}</span>
          </label>
        </fieldset>
      )}

      {!canTalkToServer && (
        <div className="space-y-2">
          <p role="status" className="muted">{t('consent.waiting')}</p>
          {!hasOnlineSession && (
            <Button disabled={retryingSession} onClick={() => { void handleRetrySession() }}>
              {t('common.retry')}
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
          {t('consent.deny')}
        </Button>
        {!hasUnsupportedScopes && (
          <Button
            variant="primary"
            className="flex-1"
            disabled={!canTalkToServer || busy}
            onClick={() => { void handleDecision(true) }}
          >
            {t('consent.allow')}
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
          <h1>{t('consent.invalidTitle')}</h1>
          <p role="alert" className="muted">
            {t('consent.invalid')}
          </p>
          <p className="text-[0.875rem]">
            <Link to="/">{t('consent.backToToday')}</Link>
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
