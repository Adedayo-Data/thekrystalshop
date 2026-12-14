import { Navigate, Outlet } from 'react-router'
import { useSellerSession } from '../lib/useSellerSession'
import { hasSessionHint } from '../lib/session'
import LoadingState from './LoadingState'

/**
 * Sends a seller who is already signed in straight to the app instead of the login or signup page. A browser that has
 * never signed in sees the form at once, with no waiting and no request.
 */
export default function RedirectIfSignedIn() {
  const { status } = useSellerSession()
  if (status === 'signedIn') return <Navigate to="/app" replace />
  if (status === 'unknown' && hasSessionHint()) {
    return (
      <main className="mx-auto w-full max-w-md px-4 py-8">
        <LoadingState message="Signing you in" />
      </main>
    )
  }
  return <Outlet />
}
