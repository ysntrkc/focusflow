import { useLayoutEffect, useState, type FormEvent } from 'react'
import { Link, Navigate, useLocation } from 'react-router'
import { ApiError, getErrorMessage } from '../api/client'
import type { ProblemDetail } from '../api/schema'
import { SessionLoading, useAuth } from '../auth/AuthProvider'
import { Button } from '../ui/Button'
import { TextField } from '../ui/TextField'
import { t } from '../i18n'
import { LanguageToggle } from '../settings/LanguageSection'

export function RegisterPage() {
  const { isLoading, register, user } = useAuth()
  const { hash } = useLocation()
  const [inviteCode, setInviteCode] = useState('')
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const [fieldErrors, setFieldErrors] = useState<ProblemDetail['errors']>()

  useLayoutEffect(() => {
    const { pathname, search, hash: currentHash } = window.location
    const code = new URLSearchParams(currentHash.slice(1)).get('code')
    if (code === null) return

    window.history.replaceState(window.history.state, '', pathname + search)
    setInviteCode(code)
  }, [hash])

  function messagesFor(field: string) {
    return fieldErrors?.filter((error) => error.field === field).map((error) => error.message).join(' ')
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (pending) return

    const fields = new FormData(event.currentTarget)
    const displayName = fields.get('displayName')
    const email = fields.get('email')
    const password = fields.get('password')
    if (typeof displayName !== 'string' || typeof email !== 'string' || typeof password !== 'string') return

    setPending(true)
    setError('')
    setFieldErrors(undefined)
    try {
      await register({
        inviteCode: inviteCode.trim(),
        displayName: displayName.trim(),
        email: email.trim(),
        password,
      })
    } catch (error) {
      setError(getErrorMessage(error, t('register.failed')))
      if (error instanceof ApiError) setFieldErrors(error.problem.errors)
    } finally {
      setPending(false)
    }
  }

  if (isLoading) return <SessionLoading />
  if (user) return <Navigate to="/" replace />

  const inviteCodeError = messagesFor('inviteCode')
  const displayNameError = messagesFor('displayName')
  const emailError = messagesFor('email')
  const passwordError = messagesFor('password')

  return (
    <main className="mx-auto max-w-md px-5 py-12">
      <div className="panel space-y-6">
        <div className="flex items-baseline justify-between gap-3">
          <h1>{t('register.title')}</h1>
          <LanguageToggle />
        </div>
        <form
          className="space-y-4"
          onSubmit={(event) => { void submit(event) }}
          aria-describedby={error ? 'register-error' : undefined}
        >
          <TextField
            id="invite-code"
            name="inviteCode"
            label={t('register.code')}
            value={inviteCode}
            onChange={(event) => setInviteCode(event.target.value)}
            autoComplete="off"
            spellCheck={false}
            required
            error={inviteCodeError || undefined}
          />
          <TextField
            id="display-name"
            name="displayName"
            label={t('register.displayName')}
            autoComplete="nickname"
            required
            error={displayNameError || undefined}
          />
          <TextField
            id="register-email"
            name="email"
            label={t('login.email')}
            type="email"
            autoComplete="email"
            required
            error={emailError || undefined}
          />
          <TextField
            id="register-password"
            name="password"
            label={t('login.password')}
            type="password"
            autoComplete="new-password"
            minLength={12}
            required
            hint={t('register.passwordHint')}
            error={passwordError || undefined}
          />
          {error && <p className="error" id="register-error" role="alert">{error}</p>}
          <Button variant="primary" className="w-full" type="submit" disabled={pending}>
            {pending ? t('register.pending') : t('register.title')}
          </Button>
        </form>
        <p className="text-[0.875rem]">
          <Link to="/login">{t('login.title')}</Link>
        </p>
      </div>
    </main>
  )
}
