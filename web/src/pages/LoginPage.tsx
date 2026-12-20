import { useState, type FormEvent } from 'react'
import { Link } from 'react-router'
import { ApiError, getErrorMessage } from '../api/client'
import { useAuth } from '../auth/AuthProvider'
import { Button } from '../ui/Button'
import { TextField } from '../ui/TextField'
import { t } from '../i18n'
import { LanguageToggle } from '../settings/LanguageSection'

function retryMessage(retryAfter: string | null) {
  const seconds = retryAfter && /^\d+$/.test(retryAfter)
    ? Number(retryAfter)
    : Math.ceil((Date.parse(retryAfter ?? '') - Date.now()) / 1000)
  return Number.isFinite(seconds) && seconds > 0
    ? t('login.retryAfterSeconds', { seconds })
    : t('login.retryLater')
}

export function LoginPage() {
  const { signIn } = useAuth()
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (pending) return

    const fields = new FormData(event.currentTarget)
    const email = fields.get('email')
    const password = fields.get('password')
    if (typeof email !== 'string' || typeof password !== 'string') return

    setPending(true)
    setError('')
    try {
      await signIn({ email: email.trim(), password })
    } catch (error) {
      const message = getErrorMessage(error, t('login.failed'))
      setError(error instanceof ApiError && error.status === 429
        ? `${message} ${retryMessage(error.retryAfter)}`
        : message)
    } finally {
      setPending(false)
    }
  }

  return (
    <main className="mx-auto max-w-md px-5 py-12">
      <div className="panel space-y-6">
        <div className="flex items-baseline justify-between gap-3">
          <h1>{t('login.title')}</h1>
          <LanguageToggle />
        </div>
        <form
          className="space-y-4"
          onSubmit={(event) => { void submit(event) }}
          aria-describedby={error ? 'login-error' : undefined}
        >
          <TextField
            id="login-email"
            name="email"
            label={t('login.email')}
            type="email"
            autoComplete="username"
            required
          />
          <TextField
            id="login-password"
            name="password"
            label={t('login.password')}
            type="password"
            autoComplete="current-password"
            required
          />
          {error && <p className="error" id="login-error" role="alert">{error}</p>}
          <Button variant="primary" className="w-full" type="submit" disabled={pending}>
            {pending ? t('login.pending') : t('login.title')}
          </Button>
        </form>
        <p className="text-[0.875rem]">
          <Link to="/register">{t('login.register')}</Link>
        </p>
      </div>
    </main>
  )
}
