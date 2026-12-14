import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { googleExchange } from '../api/auth'
import LoadingState from '../components/LoadingState'
import { setSellerSession } from '../lib/session'
import { useSeo } from '../lib/useSeo'

/** Lands here after Google. Reads the one-time code from the URL fragment, removes it, and signs the seller in. */
export default function GoogleCallbackPage() {
  useSeo({ title: 'Signing in | Kiosq', description: 'Signing you in.', path: '/auth/google', noindex: true })
  const navigate = useNavigate()
  const started = useRef(false)
  const [failed, setFailed] = useState(false)

  useEffect(() => {
    if (started.current) return
    started.current = true
    const code = new URLSearchParams(window.location.hash.replace(/^#/, '')).get('code')
    window.history.replaceState(null, '', '/auth/google')
    if (!code) {
      // One-time start-up from the URL, so setState here is intended.
      // eslint-disable-next-line react-hooks/set-state-in-effect
      setFailed(true)
      return
    }
    googleExchange(code).then(
      (res) => {
        setSellerSession(res.token, res.expiresAt)
        navigate(res.profile.whatsappPhone ? '/app' : '/app/profile', { replace: true })
      },
      () => setFailed(true),
    )
  }, [navigate])

  if (!failed) {
    return (
      <main className="mx-auto w-full max-w-md px-4 py-8">
        <LoadingState message="Signing you in" />
      </main>
    )
  }
  return (
    <main className="mx-auto flex w-full max-w-md flex-col gap-4 px-4 py-8">
      <p role="alert" className="text-base font-bold text-danger">
        Google sign-in did not work. Try again or use your email.
      </p>
      <Link to="/login" className="font-bold underline">
        Back to log in
      </Link>
    </main>
  )
}
