import { useEffect, useRef, useState, type FormEvent } from 'react'
import {
  PERSONAL_TOKEN_PREFIX,
  type ApiToken,
  type CreateApiTokenRequest,
  type CreatedApiToken,
} from '../api/assistants'
import { getErrorMessage } from '../api/client'
import { defaultUserSettings } from '../api/phase1'
import {
  useApiTokensQuery,
  useCreateApiTokenMutation,
  useRevokeApiTokenMutation,
  useSettingsQuery,
} from '../api/queries'
import { Button } from '../ui/Button'
import { Dialog } from '../ui/Dialog'
import { TextField } from '../ui/TextField'
import { useCopy } from './useCopy'
import { intlLocale, t } from '../i18n'
import { TASKS_WRITE_SCOPE } from './scopeCopy'

type ExpiryOption = CreateApiTokenRequest['expiresInDays']
type TokenScope = NonNullable<CreateApiTokenRequest['scopes']>[number]
const EXPIRY_OPTIONS: readonly ExpiryOption[] = [30, 90, 365]
const TOKEN_SCOPE_OPTIONS: readonly { value: TokenScope; label: string }[] = [
  { value: 'read', label: t('tokens.scope.read') },
  { value: TASKS_WRITE_SCOPE, label: t('tokens.scope.tasks') },
  { value: 'runs:write', label: t('tokens.scope.runs') },
  { value: 'words:write', label: t('tokens.scope.words') },
]

function formatInstantDate(iso: string, timeZone: string): string {
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return iso
  try {
    return new Intl.DateTimeFormat(intlLocale(), {
      dateStyle: 'medium',
      timeZone,
    }).format(date)
  } catch {
    return new Intl.DateTimeFormat(intlLocale(), { dateStyle: 'medium' }).format(date)
  }
}

export function PersonalTokensSection() {
  const tokens = useApiTokensQuery()
  const createToken = useCreateApiTokenMutation()
  const revokeToken = useRevokeApiTokenMutation()
  const settings = useSettingsQuery()
  const timeZone = settings.data?.timeZone ?? defaultUserSettings.timeZone

  const [name, setName] = useState('')
  const [expiresInDays, setExpiresInDays] = useState<ExpiryOption>(90)
  const [scopes, setScopes] = useState<TokenScope[]>(['read'])
  const [createdToken, setCreatedToken] = useState<CreatedApiToken | null>(null)
  const [pendingRevoke, setPendingRevoke] = useState<ApiToken | null>(null)
  const { copied, copyError, copy, reset: resetCopy } = useCopy()
  const headingRef = useRef<HTMLHeadingElement>(null)
  const nameInputRef = useRef<HTMLInputElement>(null)
  const revokeButtonRefs = useRef(new Map<string, HTMLButtonElement>())
  const creatingRef = useRef(false)
  const revokingRef = useRef(false)
  const shouldFocusNameInputRef = useRef(false)
  const pendingFocusAfterRevokeRef = useRef<{ preferredIds: string[] } | null>(null)

  useEffect(() => () => {
    setCreatedToken(null)
  }, [])

  useEffect(() => {
    if (createdToken === null && shouldFocusNameInputRef.current) {
      shouldFocusNameInputRef.current = false
      nameInputRef.current?.focus()
    }
  }, [createdToken])

  useEffect(() => {
    if (pendingRevoke !== null || !pendingFocusAfterRevokeRef.current) return
    const { preferredIds } = pendingFocusAfterRevokeRef.current
    pendingFocusAfterRevokeRef.current = null

    for (const id of preferredIds) {
      const button = revokeButtonRefs.current.get(id)
      if (button && button.isConnected) {
        button.focus()
        return
      }
    }
    const firstRemaining = tokens.data?.find(
      (token) => token.id && revokeButtonRefs.current.get(token.id)?.isConnected,
    )
    if (firstRemaining?.id) {
      revokeButtonRefs.current.get(firstRemaining.id)?.focus()
      return
    }
    headingRef.current?.focus()
  }, [pendingRevoke, tokens.data])

  function toggleScope(scope: TokenScope) {
    setScopes((current) => {
      const next = new Set(current)
      if (next.delete(scope)) {
        // Task changes go through MCP, which always needs read.
        if (scope === 'read') next.delete(TASKS_WRITE_SCOPE)
      } else {
        next.add(scope)
        if (scope === TASKS_WRITE_SCOPE) next.add('read')
      }
      return TOKEN_SCOPE_OPTIONS.map((option) => option.value).filter((item) => next.has(item))
    })
  }

  function handleCreate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const trimmed = name.trim()
    if (!trimmed || scopes.length === 0 || creatingRef.current || createToken.isPending) return

    creatingRef.current = true
    createToken.mutate({ name: trimmed, expiresInDays, scopes }, {
      onSuccess: (created) => {
        setName('')
        setScopes(['read'])
        resetCopy()
        setCreatedToken(created)
      },
      onSettled: () => {
        creatingRef.current = false
      },
    })
  }

  function closeCreatedDialog() {
    shouldFocusNameInputRef.current = true
    setCreatedToken(null)
    resetCopy()
    createToken.reset()
  }

  function closeRevokeDialog() {
    if (revokingRef.current || revokeToken.isPending) return
    setPendingRevoke(null)
    revokeToken.reset()
  }

  function confirmRevoke() {
    if (!pendingRevoke?.id || revokingRef.current || revokeToken.isPending) return
    const targetId = pendingRevoke.id
    const list = tokens.data ?? []
    const index = list.findIndex((item) => item.id === targetId)
    const preferredIds: string[] = []
    if (index >= 0) {
      const next = list[index + 1]
      const prev = list[index - 1]
      if (next?.id) preferredIds.push(next.id)
      if (prev?.id) preferredIds.push(prev.id)
    }

    revokingRef.current = true
    revokeToken.mutate(targetId, {
      onSuccess: () => {
        revokingRef.current = false
        pendingFocusAfterRevokeRef.current = { preferredIds }
        setPendingRevoke(null)
        revokeToken.reset()
      },
      onError: () => {
        revokingRef.current = false
      },
    })
  }

  return (
    <section aria-labelledby="personal-tokens-title" className="space-y-5">
      <div className="space-y-1">
        <h2 id="personal-tokens-title" ref={headingRef} tabIndex={-1}>{t('tokens.title')}</h2>
        <p className="muted">
          {t('tokens.intro')}
        </p>
      </div>

      <form onSubmit={handleCreate} className="space-y-4">
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField
            ref={nameInputRef}
            id="personal-token-name"
            label={t('tokens.name')}
            maxLength={60}
            required
            value={name}
            onChange={(event) => setName(event.target.value)}
            disabled={createToken.isPending}
          />
          <div>
            <label htmlFor="personal-token-expiry">{t('tokens.expiry')}</label>
            <select
              id="personal-token-expiry"
              value={expiresInDays}
              onChange={(event) => {
                const value = EXPIRY_OPTIONS.find((option) => String(option) === event.target.value)
                if (value) setExpiresInDays(value)
              }}
              disabled={createToken.isPending}
            >
              {EXPIRY_OPTIONS.map((days) => (
                <option key={days} value={days}>
                  {t('tokens.days', { count: days })}
                </option>
              ))}
            </select>
          </div>
        </div>

        <fieldset className="space-y-2" disabled={createToken.isPending}>
          <legend className="text-[0.875rem] font-semibold text-ink">{t('tokens.scopes')}</legend>
          <div className="flex flex-wrap gap-x-5 gap-y-2">
            {TOKEN_SCOPE_OPTIONS.map((option) => {
              const checked = scopes.includes(option.value)
              return (
                <label
                  key={option.value}
                  className="inline-flex cursor-pointer items-center gap-2 text-[0.9375rem] font-normal text-ink"
                >
                  <input
                    type="checkbox"
                    checked={checked}
                    onChange={() => toggleScope(option.value)}
                    className="h-4 w-4 cursor-pointer"
                  />
                  <span>{option.label}</span>
                </label>
              )
            })}
          </div>
          {scopes.length === 0 && (
            <p className="muted">{t('tokens.pickScope')}</p>
          )}
        </fieldset>

        {createToken.isError && (
          <p role="alert" className="error">
            {getErrorMessage(createToken.error, t('tokens.createFailed'))}
          </p>
        )}

        <div>
          <Button
            variant="primary"
            type="submit"
            disabled={createToken.isPending || !name.trim() || scopes.length === 0}
          >
            {createToken.isPending ? t('tokens.creating') : t('tokens.create')}
          </Button>
        </div>
      </form>

      {tokens.isPending && (
        <p role="status" className="muted">{t('tokens.loading')}</p>
      )}

      {tokens.isError && (
        <div className="space-y-2">
          <p role="alert" className="error">
            {getErrorMessage(tokens.error, t('tokens.loadFailed'))}
          </p>
          <Button onClick={() => { void tokens.refetch() }}>{t('common.retry')}</Button>
        </div>
      )}

      {tokens.data && tokens.data.length === 0 && (
        <p className="muted">{t('tokens.empty')}</p>
      )}

      {tokens.data && tokens.data.length > 0 && (
        <ul className="divide-y divide-line border-y border-line">
          {tokens.data.map((token, index) => {
            const key = token.id ?? `${token.name ?? 'token'}-${index}`
            return (
              <li
                key={key}
                className="flex flex-wrap items-center justify-between gap-3 py-3.5"
              >
                <div className="min-w-0 space-y-0.5">
                  <div className="flex flex-wrap items-baseline gap-2">
                    <p className="font-semibold text-ink wrap-anywhere">
                      {token.name}
                    </p>
                    <code className="font-mono text-[0.875rem] text-ink-soft">
                      {PERSONAL_TOKEN_PREFIX}…
                    </code>
                  </div>
                  {token.scopes && token.scopes.length > 0 && (
                    <div className="flex flex-wrap gap-1.5 pt-0.5" aria-label={t('tokens.scopesLabel')}>
                      {token.scopes.map((scope) => (
                        <code
                          key={scope}
                          className="rounded-full border border-line bg-surface px-2 py-0.5 font-mono text-[0.75rem] text-ink-soft"
                        >
                          {scope}
                        </code>
                      ))}
                    </div>
                  )}
                  {token.expiresAt && (
                    <p className="muted">
                      {t('tokens.expires')}{' '}
                      <time dateTime={token.expiresAt}>
                        {formatInstantDate(token.expiresAt, timeZone)}
                      </time>
                    </p>
                  )}
                  <p className="muted">
                    {token.lastUsedAt ? (
                      <>
                        {t('apps.lastUsed')}{' '}
                        <time dateTime={token.lastUsedAt}>
                          {formatInstantDate(token.lastUsedAt, timeZone)}
                        </time>
                      </>
                    ) : (
                      t('apps.neverUsed')
                    )}
                  </p>
                </div>
                {token.id && (
                  <Button
                    ref={(node) => {
                      const id = token.id
                      if (!id) return
                      if (node) revokeButtonRefs.current.set(id, node)
                      else revokeButtonRefs.current.delete(id)
                    }}
                    variant="danger"
                    aria-label={token.name ? t('tokens.revokeNamed', { name: token.name }) : undefined}
                    onClick={() => {
                      revokeToken.reset()
                      setPendingRevoke(token)
                    }}
                  >
                    {t('tokens.revoke')}
                  </Button>
                )}
              </li>
            )
          })}
        </ul>
      )}

      <Dialog
        open={createdToken !== null}
        title={t('tokens.createdTitle')}
        onClose={closeCreatedDialog}
      >
        {createdToken?.token && (
          <div className="space-y-4">
            <p className="muted">{t('tokens.onlyOnce')}</p>
            <div className="space-y-1.5">
              <label htmlFor="created-personal-token">{t('tokens.token')}</label>
              <input
                id="created-personal-token"
                type="text"
                readOnly
                value={createdToken.token}
                onFocus={(event) => event.currentTarget.select()}
                className="font-mono text-[0.875rem]"
              />
            </div>
            {copyError && (
              <p role="status" className="muted">
                {t('tokens.copyFailed')}
              </p>
            )}
            <div className="flex flex-wrap justify-end gap-2">
              <Button onClick={() => { void copy(createdToken.token!) }}>
                {copied ? t('guide.copied') : t('guide.copy')}
              </Button>
              <Button variant="primary" onClick={closeCreatedDialog}>
                {t('tokens.done')}
              </Button>
            </div>
          </div>
        )}
      </Dialog>

      <Dialog
        open={pendingRevoke !== null}
        title={t('tokens.revokeTitle')}
        onClose={closeRevokeDialog}
        dismissible={!revokeToken.isPending}
      >
        {pendingRevoke && (
          <div className="space-y-4">
            <p className="wrap-anywhere">
              {t('tokens.revokeConfirm', { name: pendingRevoke.name ?? '' })}
            </p>
            {revokeToken.isError && (
              <p role="alert" className="error">
                {getErrorMessage(revokeToken.error, t('tokens.revokeFailed'))}
              </p>
            )}
            <div className="flex flex-wrap justify-end gap-2">
              <Button variant="ghost" disabled={revokeToken.isPending} onClick={closeRevokeDialog}>{t('common.cancel')}</Button>
              <Button
                variant="danger"
                disabled={revokeToken.isPending}
                onClick={confirmRevoke}
              >
                {revokeToken.isPending ? t('tokens.revoking') : t('tokens.revoke')}
              </Button>
            </div>
          </div>
        )}
      </Dialog>
    </section>
  )
}
