import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { Link } from 'react-router'
import { apiRequest, getErrorMessage } from '../api/client'
import type { InviteResponse, InviteStatus, InviteSummaryResponse } from '../api/schema'
import { writeClipboardText } from '../native'
import { Button } from '../ui/Button'
import { TextField } from '../ui/TextField'
import { intlLocale, t } from '../i18n'

const invitesKey = ['invites']
const expiryDays = [1, 7, 30] as const
type Expiry = (typeof expiryDays)[number]

const statusLabels: Record<InviteStatus, string> = {
  PENDING: t('invites.status.PENDING'),
  ACCEPTED: t('invites.status.ACCEPTED'),
  EXPIRED: t('invites.status.EXPIRED'),
  REVOKED: t('invites.status.REVOKED'),
}

const dateFormat = new Intl.DateTimeFormat(intlLocale(), { dateStyle: 'medium', timeStyle: 'short' })

export function InvitesPage() {
  const queryClient = useQueryClient()
  const [createdInvite, setCreatedInvite] = useState<InviteResponse | null>(null)
  const [copyStatus, setCopyStatus] = useState('')

  const invites = useQuery({
    queryKey: invitesKey,
    queryFn: ({ signal }) => apiRequest<InviteSummaryResponse[]>('/invites', { signal }),
    retry: false,
  })

  const createInvite = useMutation({
    mutationFn: (body: { email?: string; expiresInDays: Expiry }) =>
      apiRequest<InviteResponse>('/invites', { method: 'POST', body }),
    gcTime: 0,
  })

  const revokeInvite = useMutation({
    mutationFn: (id: string) =>
      apiRequest<void>(`/invites/${encodeURIComponent(id)}`, { method: 'DELETE' }),
    onSuccess: (_, id) => {
      queryClient.setQueryData<InviteSummaryResponse[]>(invitesKey, (list) =>
        list?.map((invite) => invite.id === id ? { ...invite, status: 'REVOKED' } : invite),
      )
      return queryClient.invalidateQueries({ queryKey: invitesKey })
    },
  })

  function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (createInvite.isPending) return

    const fields = new FormData(event.currentTarget)
    const emailField = fields.get('email')
    const email = typeof emailField === 'string' ? emailField.trim() : ''
    const expiry = fields.get('expiresInDays')
    const expiresInDays = expiryDays.find((days) => String(days) === expiry) ?? 7

    createInvite.mutate({ ...(email ? { email } : {}), expiresInDays }, {
      onSuccess: (invite) => {
        setCreatedInvite(invite)
        setCopyStatus('')
        createInvite.reset()
        void queryClient.invalidateQueries({ queryKey: invitesKey })
      },
    })
  }

  function revoke(id: string) {
    if (window.confirm(t('invites.revokeConfirm'))) revokeInvite.mutate(id)
  }

  async function copy(value: string, message: string) {
    try {
      await writeClipboardText(value)
      setCopyStatus(message)
    } catch {
      setCopyStatus(t('invites.copyFailed'))
    }
  }

  return (
    <div className="space-y-8">
      <header className="space-y-2">
        <Link className="text-[0.875rem]" to="/settings">{t('invites.settings')}</Link>
        <h1>{t('invites.title')}</h1>
      </header>

      <section className="space-y-4 border-b border-line pb-8" aria-labelledby="create-invite-title">
        <h2 id="create-invite-title">{t('invites.create')}</h2>
        <form
          className="space-y-4"
          onSubmit={create}
          aria-describedby={createInvite.isError ? 'create-invite-error' : undefined}
        >
          <div className="grid gap-4 sm:grid-cols-2">
            <TextField
              id="invite-email"
              name="email"
              label={t('invites.email')}
              type="email"
            />
            <div>
              <label htmlFor="invite-expiry">{t('invites.expiry')}</label>
              <select id="invite-expiry" name="expiresInDays" defaultValue="7">
                {expiryDays.map((days) => <option key={days} value={days}>{t('invites.days', { count: days })}</option>)}
              </select>
            </div>
          </div>
          {createInvite.isError && (
            <p className="error" id="create-invite-error" role="alert">
              {getErrorMessage(createInvite.error, t('invites.createFailed'))}
            </p>
          )}
          <Button variant="primary" type="submit" disabled={createInvite.isPending}>
            {createInvite.isPending ? t('invites.creating') : t('invites.create')}
          </Button>
        </form>
      </section>

      {createdInvite && (
        <section className="panel space-y-4" aria-labelledby="created-invite-title">
          <div role="status">
            <h2 id="created-invite-title">{t('invites.created')}</h2>
            <p className="muted">{t('invites.shownOnce')}</p>
          </div>
          <dl className="space-y-3">
            <div>
              <dt className="text-[0.875rem] font-semibold">{t('invites.code')}</dt>
              <dd className="mt-1 flex flex-wrap items-center gap-2">
                <code className="min-w-0 break-all rounded-[8px] border border-line bg-ground px-2.5 py-1 text-[0.875rem]">
                  {createdInvite.code}
                </code>
                <Button onClick={() => { void copy(createdInvite.code, t('invites.codeCopied')) }}>
                  {t('invites.copyCode')}
                </Button>
              </dd>
            </div>
            <div>
              <dt className="text-[0.875rem] font-semibold">{t('invites.link')}</dt>
              <dd className="mt-1 flex flex-wrap items-center gap-2">
                <code className="min-w-0 break-all rounded-[8px] border border-line bg-ground px-2.5 py-1 text-[0.875rem]">
                  {createdInvite.link}
                </code>
                <Button onClick={() => { void copy(createdInvite.link, t('invites.linkCopied')) }}>
                  {t('invites.copyLink')}
                </Button>
              </dd>
            </div>
          </dl>
          <p className="muted" role="status">{copyStatus}</p>
          <Button onClick={() => setCreatedInvite(null)}>{t('common.close')}</Button>
        </section>
      )}

      <section className="space-y-3" aria-labelledby="invite-list-title">
        <h2 id="invite-list-title">{t('invites.list')}</h2>
        {invites.isPending && <p className="muted" role="status">{t('invites.loading')}</p>}
        {invites.isError && (
          <div className="space-y-2">
            <p className="error" role="alert">{getErrorMessage(invites.error, t('invites.loadFailed'))}</p>
            <Button disabled={invites.isFetching} onClick={() => { void invites.refetch() }}>
              {t('common.retry')}
            </Button>
          </div>
        )}
        {revokeInvite.isError && (
          <p className="error" role="alert">
            {getErrorMessage(revokeInvite.error, t('invites.revokeFailed'))}
          </p>
        )}
        {invites.data?.length === 0 && <p className="muted">{t('invites.empty')}</p>}
        {invites.data && invites.data.length > 0 && (
          <ul className="divide-y divide-line border-t border-b border-line">
            {invites.data.map((invite) => (
              <li key={invite.id} className="flex flex-wrap items-center justify-between gap-3 py-3.5">
                <div className="min-w-0 space-y-0.5">
                  <p className="break-all font-semibold text-ink">{invite.email ?? t('invites.noEmail')}</p>
                  <p className="muted">
                    {t('invites.expires')} <time dateTime={invite.expiresAt}>{dateFormat.format(new Date(invite.expiresAt))}</time>
                  </p>
                </div>
                <div className="flex flex-wrap items-center gap-3">
                  <span className={invite.status === 'PENDING'
                    ? 'text-[0.875rem] font-semibold text-hema'
                    : 'text-[0.875rem] text-ink-soft'}>
                    {statusLabels[invite.status]}
                  </span>
                  {invite.status === 'PENDING' && (
                    <Button
                      onClick={() => revoke(invite.id)}
                      disabled={revokeInvite.isPending}
                      aria-label={invite.email ? t('invites.revokeNamed', { email: invite.email }) : undefined}
                    >
                      {t('invites.revoke')}
                    </Button>
                  )}
                </div>
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  )
}
