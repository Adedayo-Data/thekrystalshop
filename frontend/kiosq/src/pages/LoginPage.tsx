import { useState } from 'react'
import type { FormEvent } from 'react'
import { Link, useNavigate } from 'react-router'
import { login } from '../api/auth'
import { ApiError } from '../api/client'
import Button from '../components/Button'
import Field from '../components/Field'
import GoogleButton from '../components/GoogleButton'
import Logo from '../components/Logo'
import { messageFor } from '../lib/errors'
import tokenStore from '../lib/tokenStore'
import { useSeo } from '../lib/useSeo'

export default function LoginPage() {
  useSeo({
    title: 'Log in to Kiosq',
    description: 'Log in to your Kiosq store.',
    path: '/login',
    noindex: true,
  })
  const navigate = useNavigate()
  const [identifier, setIdentifier] = useState('')
  const [password, setPassword] = useState('')
  const [idError, setIdError] = useState<string | undefined>()
  const [pwError, setPwError] = useState<string | undefined>()
  const [formError, setFormError] = useState<string | null>(null)
  const [loading, setLoading] = useState(false)
  const googleFailed = window.location.hash === '#error=google'

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    const id = identifier.trim()
    const idMsg = id ? undefined : 'Enter your email or phone number'
    const pwMsg = password ? undefined : 'Enter your password'
    setIdError(idMsg)
    setPwError(pwMsg)
    setFormError(null)
    if (idMsg || pwMsg) return

    setLoading(true)
    try {
      const res = await login({ identifier: id, password })
      tokenStore.setSeller(res.token)
      navigate('/app')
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
      <h1 className="text-center text-2xl font-extrabold text-ink">Log in</h1>
      {googleFailed ? (
        <p role="alert" className="text-center text-sm font-semibold text-danger">
          Google sign-in did not work. Try again or use your email.
        </p>
      ) : null}
      <GoogleButton />
      <p className="text-center text-sm text-hint">or log in with your details</p>
      <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
        <Field
          label="Email or phone number"
          autoComplete="username"
          value={identifier}
          error={idError}
          onChange={(e) => setIdentifier(e.target.value)}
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
      <p className="text-center text-sm text-ink">
        New here?{' '}
        <Link to="/signup" className="font-bold underline">
          Create your store
        </Link>
      </p>
    </main>
  )
}
