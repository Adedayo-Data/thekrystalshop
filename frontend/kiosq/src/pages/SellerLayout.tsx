import { Outlet, useNavigate } from 'react-router'
import { getProfile } from '../api/seller'
import AppHeader from '../components/AppHeader'
import Button from '../components/Button'
import SellerTabs from '../components/SellerTabs'
import tokenStore, { tokenExpiresSoon } from '../lib/tokenStore'
import { useAsync } from '../lib/useAsync'

export default function SellerLayout() {
  const navigate = useNavigate()
  const { state } = useAsync(getProfile, [])
  const token = tokenStore.getSeller()
  const expiresSoon = token ? tokenExpiresSoon(token) : false

  function logout() {
    tokenStore.clearSeller()
    navigate('/login', { replace: true })
  }

  return (
    <div className="mx-auto flex min-h-dvh max-w-3xl flex-col bg-paper">
      <AppHeader
        storeName={state.status === 'ready' ? state.data.storeName : undefined}
        action={
          <Button variant="secondary" onClick={logout} className="px-4">
            Log out
          </Button>
        }
      />
      {expiresSoon ? (
        <p role="status" className="border-b-2 border-ink bg-warn-wash px-4 py-2 text-sm text-ink">
          Your login expires soon. Log in again to keep working.
        </p>
      ) : null}
      <main className="flex-1 px-4 py-4">
        <Outlet />
      </main>
      <SellerTabs />
    </div>
  )
}
