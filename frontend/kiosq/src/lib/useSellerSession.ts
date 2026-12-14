import { useEffect, useSyncExternalStore } from 'react'
import { ensureSellerSession } from '../api/client'
import { getSessionStatus, resetSessionStatus, subscribeSession } from './session'
import type { SessionStatus } from './session'

/**
 * The seller's sign-in state for the page. On first use it asks the server to restore the session from the refresh
 * cookie (only if this browser has signed in before). `retry` tries again after the server could not be reached.
 */
export function useSellerSession(): { status: SessionStatus; retry: () => void } {
  const status = useSyncExternalStore(subscribeSession, getSessionStatus, () => 'unknown' as SessionStatus)
  useEffect(() => {
    void ensureSellerSession()
  }, [status])
  return {
    status,
    retry: () => {
      resetSessionStatus()
    },
  }
}
