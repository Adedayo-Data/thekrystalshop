import { Navigate, Outlet } from 'react-router'
import tokenStore from '../lib/tokenStore'
import { useNoIndex } from '../lib/useNoIndex'

/** Checks only that an admin token exists. The server decides access. */
export default function RequireAdmin() {
  useNoIndex()
  if (!tokenStore.getAdmin()) return <Navigate to="/admin/login" replace />
  return <Outlet />
}
