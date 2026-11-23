import { Navigate, Outlet } from 'react-router'
import { hasActiveSellerSession } from '../lib/tokenStore'

/** Sends a seller who is already signed in straight to the app instead of the login or signup page. */
export default function RedirectIfSignedIn() {
  if (hasActiveSellerSession()) return <Navigate to="/app" replace />
  return <Outlet />
}
