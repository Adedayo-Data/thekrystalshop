import { useState } from 'react'
import type { FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router'
import { sendContactMessage } from '../api/support'
import { ApiError } from '../api/client'
import Button from '../components/Button'
import Field from '../components/Field'
import Icon from '../components/Icon'
import Logo from '../components/Logo'
import { SUPPORT_EMAIL } from '../lib/config'
import { messageFor } from '../lib/errors'
import { useSeo } from '../lib/useSeo'

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

type FieldErrors = Partial<Record<'contact' | 'message', string>>

/** A public form that emails the support inbox. No login needed. */
export default function ContactPage() {
  useSeo({
    title: 'Message Kiosq support',
    description: 'Write to the Kiosq team about an order, a payment or your store. We reply by email or phone.',
    path: '/contact',
  })
  const [params] = useSearchParams()
  const orderParam = params.get('order') ?? ''
  const [name, setName] = useState('')
  const [contact, setContact] = useState('')
  const [message, setMessage] = useState('')
  const [website, setWebsite] = useState('')
  const [errors, setErrors] = useState<FieldErrors>({})
  const [formError, setFormError] = useState<string | null>(null)
  const [sending, setSending] = useState(false)
  const [sent, setSent] = useState(false)
  const orderId = UUID.test(orderParam) ? orderParam : undefined

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    const next: FieldErrors = {}
    const c = contact.trim()
    const m = message.trim()
    if (!c) next.contact = 'Enter your email or phone number so we can reply'
    if (m.length < 10) next.message = 'Write a little more so we can help (at least 10 characters)'
    setErrors(next)
    setFormError(null)
    if (Object.keys(next).length > 0) return
    setSending(true)
    try {
      await sendContactMessage({ name: name.trim(), contact: c, orderId, message: m, website })
      setSent(true)
    } catch (err) {
      if (err instanceof ApiError && err.code === 'VALIDATION_ERROR') {
        setFormError(messageFor(err))
      } else if (err instanceof ApiError && err.code === 'RATE_LIMITED') {
        setFormError('Too many messages. Please wait a while, or write to ' + SUPPORT_EMAIL + '.')
      } else {
        setFormError(`We could not send your message. Please write to ${SUPPORT_EMAIL} instead.`)
      }
    } finally {
      setSending(false)
    }
  }

  return (
    <main className="mx-auto flex min-h-dvh w-full max-w-lg flex-col gap-5 px-4 py-6 md:py-10">
      <header className="flex items-center justify-between">
        <Link to="/" aria-label="Kiosq home">
          <Logo size="md" />
        </Link>
      </header>
      <h1 className="text-3xl font-extrabold tracking-tight">Message us</h1>
      <p className="text-base text-ink-soft">
        Tell us what happened and how to reach you. We read every message and reply by email or phone.
      </p>
      <p
        role="note"
        className="flex items-start gap-2 rounded-card border-2 border-warn bg-warn-wash p-3 text-sm font-semibold text-ink"
      >
        <Icon name="warning" className="mt-0.5 shrink-0 text-warn" />
        <span>
          Never send your 4-digit delivery PIN, password or bank details in a message. Kiosq will never ask for
          them.
        </span>
      </p>

      {sent ? (
        <div
          role="status"
          className="flex items-start gap-3 rounded-card border-2 border-trust bg-trust-wash p-4 text-trust"
        >
          <Icon name="check" className="mt-0.5 shrink-0" />
          <div>
            <p className="font-extrabold">Message sent</p>
            <p className="text-sm">We will reply to {contact.trim()} as soon as we can.</p>
          </div>
        </div>
      ) : (
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
          <Field label="Your name (optional)" autoComplete="name" maxLength={100} value={name}
            onChange={(e) => setName(e.target.value)} />
          <Field label="Your email or phone number" autoComplete="email" maxLength={120} value={contact}
            error={errors.contact} onChange={(e) => setContact(e.target.value)} />
          {orderId ? (
            <p className="text-sm text-ink-soft">
              About order <span className="break-all font-bold text-ink">{orderId}</span>
            </p>
          ) : null}
          <Field multiline label="Your message" rows={6} maxLength={2000} value={message}
            error={errors.message} onChange={(e) => setMessage(e.target.value)} />
          {/* Hidden from people. Bots that fill every field give themselves away here. */}
          <div aria-hidden="true" className="absolute -left-[9999px] h-0 w-0 overflow-hidden">
            <label>
              Website
              <input tabIndex={-1} autoComplete="off" value={website} onChange={(e) => setWebsite(e.target.value)} />
            </label>
          </div>
          {formError ? (
            <p role="alert" className="text-sm font-semibold text-danger">
              {formError}
            </p>
          ) : null}
          <Button type="submit" loading={sending}>
            Send message
          </Button>
        </form>
      )}
      <p className="text-sm text-ink-soft">
        You can also write to{' '}
        <a className="font-bold text-ink underline" href={`mailto:${SUPPORT_EMAIL}`}>
          {SUPPORT_EMAIL}
        </a>
        .
      </p>
    </main>
  )
}
