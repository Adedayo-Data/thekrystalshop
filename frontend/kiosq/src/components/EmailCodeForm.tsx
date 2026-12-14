import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { useNavigate } from 'react-router'
import { requestLoginCode, verifyLoginCode } from '../api/auth'
import { ApiError } from '../api/client'
import { messageFor } from '../lib/errors'
import { getRef } from '../lib/ref'
import { setSellerSession } from '../lib/session'
import Button from './Button'
import Field from './Field'

const RESEND_SECONDS = 60
const CODE_LENGTH = 6

/**
 * Sign in or sign up with an emailed code. One flow for both: a new email becomes a store only after the right code is
 * typed, so there is no separate sign-up form. Step one asks for the email, step two for the 6-digit code.
 */
export default function EmailCodeForm() {
  const navigate = useNavigate()
  const [step, setStep] = useState<'email' | 'code'>('email')
  const [email, setEmail] = useState('')
  const [code, setCode] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(false)
  const [resendAt, setResendAt] = useState(0)
  const [now, setNow] = useState(() => Date.now())

  useEffect(() => {
    if (step !== 'code') return
    const timer = window.setInterval(() => setNow(Date.now()), 1000)
    return () => window.clearInterval(timer)
  }, [step])

  const secondsLeft = Math.max(0, Math.ceil((resendAt - now) / 1000))

  async function sendCode(event?: FormEvent) {
    event?.preventDefault()
    if (loading) return
    const address = email.trim()
    if (!address || !address.includes('@')) {
      setError('Enter a valid email')
      return
    }
    setError(null)
    setLoading(true)
    try {
      await requestLoginCode(address)
      setEmail(address)
      setCode('')
      setStep('code')
      const started = Date.now()
      setNow(started)
      setResendAt(started + RESEND_SECONDS * 1000)
    } catch (err) {
      setError(err instanceof ApiError ? messageFor(err) : 'Something went wrong on our side. Try again.')
    } finally {
      setLoading(false)
    }
  }

  async function verify(digits: string) {
    if (loading) return
    setError(null)
    setLoading(true)
    try {
      const ref = getRef()
      const res = await verifyLoginCode({ email, code: digits, ...(ref ? { ref } : {}) })
      setSellerSession(res.token, res.expiresAt)
      // A new store has no WhatsApp number yet, so start on the profile page.
      navigate(res.profile.whatsappPhone ? '/app' : '/app/profile', { replace: true })
    } catch (err) {
      setCode('')
      setError(err instanceof ApiError ? messageFor(err, 'code') : 'Something went wrong on our side. Try again.')
      setLoading(false)
    }
  }

  function onCodeChange(value: string) {
    const digits = value.replace(/\D/g, '').slice(0, CODE_LENGTH)
    setCode(digits)
    if (digits.length === CODE_LENGTH) void verify(digits)
  }

  function onCodeSubmit(event: FormEvent) {
    event.preventDefault()
    if (code.length !== CODE_LENGTH) {
      setError('Enter the 6-digit code from your email')
      return
    }
    void verify(code)
  }

  if (step === 'email') {
    return (
      <form onSubmit={sendCode} noValidate className="flex flex-col gap-4">
        <Field
          label="Email"
          type="email"
          inputMode="email"
          autoComplete="email"
          value={email}
          error={error ?? undefined}
          onChange={(e) => setEmail(e.target.value)}
        />
        <Button type="submit" loading={loading}>
          Send me a code
        </Button>
      </form>
    )
  }

  return (
    <form onSubmit={onCodeSubmit} noValidate className="flex flex-col gap-4">
      <p role="status" className="text-base text-ink">
        We sent a 6-digit code to <strong className="break-all">{email}</strong>. It works for 10 minutes.
      </p>
      <Field
        label="Code"
        inputMode="numeric"
        autoComplete="one-time-code"
        pattern="[0-9]*"
        maxLength={CODE_LENGTH}
        value={code}
        error={error ?? undefined}
        onChange={(e) => onCodeChange(e.target.value)}
        className="text-center text-2xl font-extrabold tracking-[0.4em]"
        autoFocus
      />
      <Button type="submit" loading={loading}>
        Continue
      </Button>
      <div className="flex flex-col items-center gap-2 text-sm text-ink">
        <button
          type="button"
          className="font-bold underline disabled:no-underline disabled:opacity-60"
          disabled={secondsLeft > 0 || loading}
          onClick={() => void sendCode()}
        >
          {secondsLeft > 0 ? `Send a new code in ${secondsLeft}s` : 'Send a new code'}
        </button>
        <button
          type="button"
          className="font-bold underline"
          onClick={() => {
            setStep('email')
            setError(null)
            setCode('')
          }}
        >
          Use a different email
        </button>
      </div>
    </form>
  )
}
