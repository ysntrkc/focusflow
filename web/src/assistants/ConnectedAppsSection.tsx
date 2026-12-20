import { useEffect, useRef, useState } from 'react'
import type { OAuthGrant } from '../api/assistants'
import { getErrorMessage } from '../api/client'
import { defaultUserSettings } from '../api/phase1'
import { useOAuthGrantsQuery, useRevokeOAuthGrantMutation, useSettingsQuery } from '../api/queries'
import { Button } from '../ui/Button'
import { Dialog } from '../ui/Dialog'

function formatInstantDate(iso: string, timeZone: string): string {
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return iso
  try {
    return new Intl.DateTimeFormat('tr-TR', {
      dateStyle: 'medium',
      timeZone,
    }).format(date)
  } catch {
    return new Intl.DateTimeFormat('tr-TR', { dateStyle: 'medium' }).format(date)
  }
}

export function ConnectedAppsSection() {
  const grants = useOAuthGrantsQuery()
  const revokeGrant = useRevokeOAuthGrantMutation()
  const settings = useSettingsQuery()
  const timeZone = settings.data?.timeZone ?? defaultUserSettings.timeZone
  const [pendingRevoke, setPendingRevoke] = useState<OAuthGrant | null>(null)
  const headingRef = useRef<HTMLHeadingElement>(null)
  const revokeButtonRefs = useRef(new Map<string, HTMLButtonElement>())
  const revokingRef = useRef(false)
  const pendingFocusAfterRevokeRef = useRef<{ preferredIds: string[] } | null>(null)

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
    const firstRemaining = grants.data?.find((grant) => revokeButtonRefs.current.get(grant.id)?.isConnected)
    if (firstRemaining) {
      revokeButtonRefs.current.get(firstRemaining.id)?.focus()
      return
    }
    headingRef.current?.focus()
  }, [pendingRevoke, grants.data])

  function closeDialog() {
    if (revokingRef.current || revokeGrant.isPending) return
    setPendingRevoke(null)
    revokeGrant.reset()
  }

  function confirmRevoke() {
    if (!pendingRevoke || revokingRef.current || revokeGrant.isPending) return
    const targetId = pendingRevoke.id
    const list = grants.data ?? []
    const index = list.findIndex((item) => item.id === targetId)
    const preferredIds: string[] = []
    if (index >= 0) {
      const next = list[index + 1]
      const prev = list[index - 1]
      if (next?.id) preferredIds.push(next.id)
      if (prev?.id) preferredIds.push(prev.id)
    }

    revokingRef.current = true
    revokeGrant.mutate(targetId, {
      onSuccess: () => {
        revokingRef.current = false
        pendingFocusAfterRevokeRef.current = { preferredIds }
        setPendingRevoke(null)
        revokeGrant.reset()
      },
      onError: () => {
        revokingRef.current = false
      },
    })
  }

  return (
    <section aria-labelledby="connected-apps-title" className="space-y-4 border-b border-line pb-8">
      <h2 id="connected-apps-title" ref={headingRef} tabIndex={-1}>Bağlı uygulamalar</h2>

      {grants.isPending && (
        <p role="status" className="muted">Bağlı uygulamalar yükleniyor…</p>
      )}

      {grants.isError && (
        <div className="space-y-2">
          <p role="alert" className="error">
            {getErrorMessage(grants.error, 'Bağlı uygulamalar yüklenemedi. Tekrar dene.')}
          </p>
          <Button onClick={() => { void grants.refetch() }}>Tekrar dene</Button>
        </div>
      )}

      {grants.data && grants.data.length === 0 && (
        <p className="muted">Henüz bağlı uygulama yok.</p>
      )}

      {grants.data && grants.data.length > 0 && (
        <ul className="divide-y divide-line border-y border-line">
          {grants.data.map((grant) => (
            <li
              key={grant.id}
              className="flex flex-wrap items-center justify-between gap-3 py-3.5"
            >
              <div className="min-w-0 space-y-0.5">
                <p className="font-semibold text-ink wrap-anywhere">
                  {grant.clientName}
                </p>
                {grant.clientHost && (
                  <p className="muted">{grant.clientHost}</p>
                )}
                <p className="muted">
                  Bağlandı:{' '}
                  <time dateTime={grant.createdAt}>
                    {formatInstantDate(grant.createdAt, timeZone)}
                  </time>
                </p>
                <p className="muted">
                  {grant.lastUsedAt ? (
                    <>
                      Son kullanım:{' '}
                      <time dateTime={grant.lastUsedAt}>
                        {formatInstantDate(grant.lastUsedAt, timeZone)}
                      </time>
                    </>
                  ) : (
                    'Henüz kullanılmadı'
                  )}
                </p>
              </div>
              <Button
                ref={(node) => {
                  if (node) revokeButtonRefs.current.set(grant.id, node)
                  else revokeButtonRefs.current.delete(grant.id)
                }}
                variant="danger"
                aria-label={`${grant.clientName} bağlantısını kes`}
                onClick={() => {
                  revokeGrant.reset()
                  setPendingRevoke(grant)
                }}
              >
                Bağlantıyı kes
              </Button>
            </li>
          ))}
        </ul>
      )}

      <Dialog
        open={pendingRevoke !== null}
        title="Bağlantıyı kes"
        onClose={closeDialog}
        dismissible={!revokeGrant.isPending}
      >
        {pendingRevoke && (
          <div className="space-y-4">
            <p className="wrap-anywhere">
              “{pendingRevoke.clientName}” uygulamasının erişimi kaldırılacak. Devam etmek istiyor musun?
            </p>
            {revokeGrant.isError && (
              <p role="alert" className="error">
                {getErrorMessage(revokeGrant.error, 'Bağlantı kesilemedi. Tekrar dene.')}
              </p>
            )}
            <div className="flex flex-wrap justify-end gap-2">
              <Button variant="ghost" disabled={revokeGrant.isPending} onClick={closeDialog}>Vazgeç</Button>
              <Button
                variant="danger"
                disabled={revokeGrant.isPending}
                onClick={confirmRevoke}
              >
                {revokeGrant.isPending ? 'Kesiliyor…' : 'Bağlantıyı kes'}
              </Button>
            </div>
          </div>
        )}
      </Dialog>
    </section>
  )
}
