import { useState } from 'react'
import { Link } from 'react-router'
import EmailCodeForm from '../components/EmailCodeForm'
import GoogleButton from '../components/GoogleButton'
import Logo from '../components/Logo'
import PasswordLoginForm from '../components/PasswordLoginForm'
import { useSeo } from '../lib/useSeo'

export default function LoginPage() {
  useSeo({
    title: 'Log in to Kiosq',
    description: 'Log in to your Kiosq store.',
    path: '/login',
    noindex: true,
  })
  const [usePassword, setUsePassword] = useState(false)
  const googleFailed = window.location.hash === '#error=google'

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
      <p className="text-center text-sm text-hint">
        {usePassword ? 'or log in with your password' : 'or get a code by email'}
      </p>
      {usePassword ? <PasswordLoginForm /> : <EmailCodeForm />}
      <button
        type="button"
        className="text-center text-sm font-bold text-ink underline"
        onClick={() => setUsePassword((on) => !on)}
      >
        {usePassword ? 'Get a code by email instead' : 'I have a password'}
      </button>
      <p className="text-center text-sm text-ink">
        New here?{' '}
        <Link to="/signup" className="font-bold underline">
          Create your store
        </Link>
      </p>
    </main>
  )
}
