import { useState } from 'react'
import type { FormEvent } from 'react'
import { useNavigate } from 'react-router'
import { adminLogin } from '../api/auth'
import { ApiError } from '../api/client'
import Button from '../components/Button'
import Field from '../components/Field'
import Logo from '../components/Logo'
import { messageFor } from '../lib/errors'
import tokenStore from '../lib/tokenStore'

export default function AdminLoginPage() {
  const navigate = useNavigate()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [emailError, setEmailError] = useState<string | undefined>()
  const [pwError, setPwError] = useState<string | undefined>()
  const [formError, setFormError] = useState<string | null>(null)
  const [loading, setLoading] = useState(false)

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    const em = email.trim()
    const emailMsg = em ? undefined : 'Enter your email'
    const pwMsg = password ? undefined : 'Enter your password'
    setEmailError(emailMsg)
    setPwError(pwMsg)
    setFormError(null)
    if (emailMsg || pwMsg) return

    setLoading(true)
    try {
      const res = await adminLogin({ email: em, password })
      tokenStore.setAdmin(res.token)
      navigate('/admin')
    } catch (err) {
      setFormError(
        err instanceof ApiError
          ? messageFor(err, 'login')
          : 'Something went wrong on our side. Try again.',
      )
      setLoading(false)
    }
  }

  return (
    <main className="mx-auto flex min-h-screen w-full max-w-md flex-col gap-6 px-4 py-8">
      <div className="flex justify-center">
        <Logo size="lg" />
      </div>
      <h1 className="text-center text-2xl font-extrabold text-ink">Admin log in</h1>
      <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
        <Field
          label="Email"
          type="email"
          autoComplete="username"
          value={email}
          error={emailError}
          onChange={(e) => setEmail(e.target.value)}
        />
        <Field
          label="Password"
          type="password"
          autoComplete="current-password"
          value={password}
          error={pwError}
          onChange={(e) => setPassword(e.target.value)}
        />
        {formError ? (
          <p role="alert" className="text-sm font-semibold text-danger">
            {formError}
          </p>
        ) : null}
        <Button type="submit" loading={loading}>
          Log in
        </Button>
      </form>
    </main>
  )
}
