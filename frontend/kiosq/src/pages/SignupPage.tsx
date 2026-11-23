import { useState } from 'react'
import type { FormEvent } from 'react'
import { Link, useNavigate } from 'react-router'
import { register } from '../api/auth'
import { ApiError } from '../api/client'
import Button from '../components/Button'
import GoogleButton from '../components/GoogleButton'
import Field from '../components/Field'
import Logo from '../components/Logo'
import { messageFor } from '../lib/errors'
import { getRef } from '../lib/ref'
import tokenStore from '../lib/tokenStore'
import { useSeo } from '../lib/useSeo'

type FieldErrors = Partial<Record<'fullName' | 'storeName' | 'email' | 'whatsappPhone' | 'password', string>>

export default function SignupPage() {
  useSeo({
    title: 'Create your free Kiosq store',
    description: 'Open a free Kiosq store in about a minute. Share one link and let buyers pay upfront, with the money held safely until delivery.',
    path: '/signup',
  })
  const navigate = useNavigate()
  const [fullName, setFullName] = useState('')
  const [storeName, setStoreName] = useState('')
  const [email, setEmail] = useState('')
  const [whatsappPhone, setWhatsappPhone] = useState('')
  const [password, setPassword] = useState('')
  const [errors, setErrors] = useState<FieldErrors>({})
  const [formError, setFormError] = useState<string | null>(null)
  const [loading, setLoading] = useState(false)

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    const body = {
      fullName: fullName.trim(),
      storeName: storeName.trim(),
      email: email.trim(),
      whatsappPhone: whatsappPhone.trim(),
      password,
      ...(getRef() ? { ref: getRef() as string } : {}),
    }
    const next: FieldErrors = {}
    if (!body.fullName) next.fullName = 'Enter your full name'
    if (!body.storeName) next.storeName = 'Enter your store name'
    if (!body.email || !body.email.includes('@')) next.email = 'Enter a valid email'
    if (!body.whatsappPhone) next.whatsappPhone = 'Enter your WhatsApp number'
    if (body.password.length < 8) next.password = 'Use at least 8 characters'
    setErrors(next)
    setFormError(null)
    if (Object.keys(next).length > 0) return

    setLoading(true)
    try {
      const res = await register(body)
      tokenStore.setSeller(res.token)
      navigate('/app')
    } catch (err) {
      const message =
        err instanceof ApiError ? messageFor(err) : 'Something went wrong on our side. Try again.'
      if (err instanceof ApiError && /store ?name/i.test(err.message)) {
        setErrors({ storeName: message })
      } else {
        setFormError(message)
      }
      setLoading(false)
    }
  }

  return (
    <main className="mx-auto flex min-h-screen w-full max-w-md flex-col gap-6 px-4 py-8">
      <div className="flex justify-center">
        <Logo size="lg" />
      </div>
      <h1 className="text-center text-2xl font-extrabold text-ink">Create your store</h1>
      <GoogleButton label="Sign up with Google" />
      <p className="text-center text-sm text-hint">or fill in your details</p>
      <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
        <Field
          label="Full name"
          autoComplete="name"
          value={fullName}
          maxLength={100}
          error={errors.fullName}
          onChange={(e) => setFullName(e.target.value)}
        />
        <Field
          label="Store name"
          hint="Your store link comes from this name, for example usekiosq.shop/s/your-store-name"
          value={storeName}
          maxLength={100}
          error={errors.storeName}
          onChange={(e) => setStoreName(e.target.value)}
        />
        <Field
          label="Email"
          type="email"
          autoComplete="email"
          value={email}
          error={errors.email}
          onChange={(e) => setEmail(e.target.value)}
        />
        <Field
          label="WhatsApp number"
          type="tel"
          autoComplete="tel"
          inputMode="tel"
          value={whatsappPhone}
          error={errors.whatsappPhone}
          onChange={(e) => setWhatsappPhone(e.target.value)}
        />
        <Field
          label="Password"
          type="password"
          autoComplete="new-password"
          hint="At least 8 characters"
          value={password}
          error={errors.password}
          onChange={(e) => setPassword(e.target.value)}
        />
        {formError ? (
          <p role="alert" className="text-sm font-semibold text-danger">
            {formError}
          </p>
        ) : null}
        <Button type="submit" loading={loading}>
          Create account
        </Button>
      </form>
      <p className="text-center text-xs text-ink-soft">
        By signing up you agree to our{' '}
        <Link to="/terms" className="font-bold underline">
          Terms
        </Link>{' '}
        and{' '}
        <Link to="/privacy" className="font-bold underline">
          Privacy Policy
        </Link>
        .
      </p>
      <p className="text-center text-sm text-ink">
        Already have an account?{' '}
        <Link to="/login" className="font-bold underline">
          Log in
        </Link>
      </p>
    </main>
  )
}
