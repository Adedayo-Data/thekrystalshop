import { useState } from 'react'
import type { FormEvent } from 'react'
import { useNavigate } from 'react-router'
import { login } from '../api/auth'
import { ApiError } from '../api/client'
import { messageFor } from '../lib/errors'
import { setSellerSession } from '../lib/session'
import Button from './Button'
import Field from './Field'

/** Password sign-in for sellers who already have a password. It stays for one release, then goes. */
export default function PasswordLoginForm() {
  const navigate = useNavigate()
  const [identifier, setIdentifier] = useState('')
  const [password, setPassword] = useState('')
  const [idError, setIdError] = useState<string | undefined>()
  const [pwError, setPwError] = useState<string | undefined>()
  const [formError, setFormError] = useState<string | null>(null)
  const [loading, setLoading] = useState(false)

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
      setSellerSession(res.token, res.expiresAt)
      navigate('/app')
    } catch (err) {
      setFormError(
        err instanceof ApiError
          ? err.status === 404
            ? 'Password log in has been turned off. Use the email code instead.'
            : messageFor(err, 'login')
          : 'Something went wrong on our side. Try again.',
      )
      setLoading(false)
    }
  }

  return (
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
  )
}
