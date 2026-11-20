import { Navigate, Outlet } from 'react-router'
import tokenStore from '../lib/tokenStore'
import { useNoIndex } from '../lib/useNoIndex'

/** Checks only that a seller token exists. The server decides access. */
export default function RequireSeller() {
  useNoIndex()
  if (!tokenStore.getSeller()) return <Navigate to="/login" replace />
  return <Outlet />
}
