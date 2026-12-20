import { useState, type FormEvent } from 'react'
import { Link } from 'react-router'
import { ApiError, getErrorMessage } from '../api/client'
import { useAuth } from '../auth/AuthProvider'
import { Button } from '../ui/Button'
import { TextField } from '../ui/TextField'

function retryMessage(retryAfter: string | null) {
  const seconds = retryAfter && /^\d+$/.test(retryAfter)
    ? Number(retryAfter)
    : Math.ceil((Date.parse(retryAfter ?? '') - Date.now()) / 1000)
  return Number.isFinite(seconds) && seconds > 0
    ? `Yeniden denemeden önce ${seconds} saniye bekleyin.`
    : 'Yeniden denemeden önce biraz bekleyin.'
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
      const message = getErrorMessage(error, 'Giriş yapılamadı. Lütfen tekrar deneyin.')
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
        <h1>Giriş yap</h1>
        <form
          className="space-y-4"
          onSubmit={(event) => { void submit(event) }}
          aria-describedby={error ? 'login-error' : undefined}
        >
          <TextField
            id="login-email"
            name="email"
            label="E-posta"
            type="email"
            autoComplete="username"
            required
          />
          <TextField
            id="login-password"
            name="password"
            label="Parola"
            type="password"
            autoComplete="current-password"
            required
          />
          {error && <p className="error" id="login-error" role="alert">{error}</p>}
          <Button variant="primary" className="w-full" type="submit" disabled={pending}>
            {pending ? 'Giriş yapılıyor…' : 'Giriş yap'}
          </Button>
        </form>
        <p className="text-[0.875rem]">
          <Link to="/register">Davet koduyla kayıt ol</Link>
        </p>
      </div>
    </main>
  )
}
