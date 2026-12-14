import { Link } from 'react-router'
import EmailCodeForm from '../components/EmailCodeForm'
import GoogleButton from '../components/GoogleButton'
import Logo from '../components/Logo'
import { useSeo } from '../lib/useSeo'

export default function SignupPage() {
  useSeo({
    title: 'Create your free Kiosq store',
    description: 'Open a free Kiosq store in about a minute. Share one link and let buyers pay upfront, with the money held safely until delivery.',
    path: '/signup',
  })

  return (
    <main className="mx-auto flex min-h-screen w-full max-w-md flex-col gap-6 px-4 py-8">
      <div className="flex justify-center">
        <Logo size="lg" />
      </div>
      <h1 className="text-center text-2xl font-extrabold text-ink">Create your store</h1>
      <GoogleButton label="Sign up with Google" />
      <p className="text-center text-sm text-hint">or sign up with your email. No password needed.</p>
      <EmailCodeForm />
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
