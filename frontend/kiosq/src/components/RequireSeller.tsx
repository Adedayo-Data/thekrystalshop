import { Navigate, Outlet } from 'react-router'
import { ApiError } from '../api/client'
import ErrorState from './ErrorState'
import LoadingState from './LoadingState'
import { useNoIndex } from '../lib/useNoIndex'
import { useSellerSession } from '../lib/useSellerSession'

/** Waits for the session to be restored, then lets the seller in or sends them to log in. The server decides access. */
export default function RequireSeller() {
  useNoIndex()
  const { status, retry } = useSellerSession()
  if (status === 'unknown') {
    return (
      <main className="mx-auto w-full max-w-md px-4 py-8">
        <LoadingState message="Signing you in" />
      </main>
    )
  }
  if (status === 'offline') {
    return (
      <main className="mx-auto w-full max-w-md px-4 py-8">
        <ErrorState error={new ApiError(0, 'NETWORK_ERROR', 'Network request failed')} onRetry={retry} />
      </main>
    )
  }
  if (status === 'signedOut') return <Navigate to="/login" replace />
  return <Outlet />
}
