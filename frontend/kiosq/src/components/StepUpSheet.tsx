import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { requestStepUpCode, verifyStepUpCode } from '../api/auth'
import { ApiError } from '../api/client'
import { messageFor } from '../lib/errors'
import Button from './Button'
import Field from './Field'
import Sheet from './Sheet'

const CODE_LENGTH = 6
const RESEND_SECONDS = 60

export interface StepUpPass {
  token: string
  /** ISO time the pass stops working. */
  expiresAt: string
}

type Props = {
  onClose: () => void
  onVerified: (pass: StepUpPass) => void
}

/**
 * Asks for a fresh emailed code before a sensitive change (payout details). A sign-in can last weeks, so this proves the
 * person holding the phone can read the seller's email right now. Render it only while it is needed: it emails a code
 * as soon as it appears.
 */
export default function StepUpSheet({ onClose, onVerified }: Props) {
  const [code, setCode] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(false)
  const [sent, setSent] = useState(false)
  const [resendAt, setResendAt] = useState(0)
  const [now, setNow] = useState(() => Date.now())

  function send() {
    setError(null)
    requestStepUpCode().then(
      () => {
        const started = Date.now()
        setNow(started)
        setResendAt(started + RESEND_SECONDS * 1000)
        setSent(true)
      },
      (err: unknown) => {
        setError(err instanceof ApiError ? messageFor(err) : 'Something went wrong on our side. Try again.')
      },
    )
  }

  useEffect(() => {
    // Sends the first code when the sheet opens.
    let cancelled = false
    requestStepUpCode().then(
      () => {
        if (cancelled) return
        const started = Date.now()
        setNow(started)
        setResendAt(started + RESEND_SECONDS * 1000)
        setSent(true)
      },
      (err: unknown) => {
        if (cancelled) return
        setError(err instanceof ApiError ? messageFor(err) : 'Something went wrong on our side. Try again.')
      },
    )
    return () => {
      cancelled = true
    }
  }, [])

  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 1000)
    return () => window.clearInterval(timer)
  }, [])

  const secondsLeft = Math.max(0, Math.ceil((resendAt - now) / 1000))

  async function verify(digits: string) {
    if (loading) return
    setError(null)
    setLoading(true)
    try {
      const res = await verifyStepUpCode(digits)
      onVerified({ token: res.stepUpToken, expiresAt: res.expiresAt })
    } catch (err) {
      setCode('')
      setError(err instanceof ApiError ? messageFor(err, 'code') : 'Something went wrong on our side. Try again.')
      setLoading(false)
    }
  }

  function onSubmit(event: FormEvent) {
    event.preventDefault()
    if (code.length !== CODE_LENGTH) {
      setError('Enter the 6-digit code from your email')
      return
    }
    void verify(code)
  }

  return (
    <Sheet open title="Confirm it is you" onClose={onClose}>
      <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
        <p className="text-base text-ink-soft">
          {sent
            ? 'We emailed you a 6-digit code. Enter it to save your payout details.'
            : 'Sending a code to your email.'}
        </p>
        <Field
          label="Code"
          inputMode="numeric"
          autoComplete="one-time-code"
          pattern="[0-9]*"
          maxLength={CODE_LENGTH}
          value={code}
          error={error ?? undefined}
          onChange={(e) => {
            const digits = e.target.value.replace(/\D/g, '').slice(0, CODE_LENGTH)
            setCode(digits)
            if (digits.length === CODE_LENGTH) void verify(digits)
          }}
          className="text-center text-2xl font-extrabold tracking-[0.4em]"
          autoFocus
        />
        <Button type="submit" loading={loading}>
          Confirm and save
        </Button>
        <button
          type="button"
          className="text-sm font-bold underline disabled:no-underline disabled:opacity-60"
          disabled={secondsLeft > 0 || loading}
          onClick={send}
        >
          {secondsLeft > 0 ? `Send a new code in ${secondsLeft}s` : 'Send a new code'}
        </button>
        <Button variant="secondary" onClick={onClose} disabled={loading}>
          Cancel
        </Button>
      </form>
    </Sheet>
  )
}
