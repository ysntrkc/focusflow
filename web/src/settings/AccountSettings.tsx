import { useState } from 'react'
import { getErrorMessage } from '../api/client'
import { useAuth } from '../auth/AuthProvider'
import { t } from '../i18n'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'

export function AccountSettings() {
  const { user, signOut } = useAuth()
  const [signingOut, setSigningOut] = useState(false)
  const [signOutError, setSignOutError] = useState('')

  async function handleSignOut() {
    if (signingOut) return
    setSigningOut(true)
    setSignOutError('')
    try {
      await signOut()
    } catch (error) {
      setSignOutError(getErrorMessage(error, t('settings.signOutFailed')))
    } finally {
      setSigningOut(false)
    }
  }

  return (
    <section aria-labelledby="account-settings-title" className="space-y-5">
      <h2 id="account-settings-title">{t('settings.account')}</h2>
      <Card className="flex flex-wrap items-center gap-4">
        {user && (
          <>
            <span
              aria-hidden="true"
              className="inline-flex size-11 items-center justify-center rounded-full bg-hema-soft text-[1.125rem] font-bold text-hema"
            >
              {user.displayName.trim().charAt(0).toLocaleUpperCase() || '?'}
            </span>
            <p className="min-w-0 flex-1">
              <span className="block font-semibold">{user.displayName}</span>
              <span className="block truncate text-[0.875rem] text-ink-soft">{user.email}</span>
            </p>
          </>
        )}
        <Button
          onClick={() => { void handleSignOut() }}
          disabled={signingOut}
          aria-describedby={signOutError ? 'logout-error' : undefined}
        >
          {signingOut ? t('settings.signingOut') : t('settings.signOut')}
        </Button>
      </Card>
      {signOutError && (
        <p className="error" id="logout-error" role="alert">
          {signOutError}
        </p>
      )}
    </section>
  )
}
