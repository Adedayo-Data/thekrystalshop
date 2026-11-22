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
    <div className="flex min-h-dvh flex-col bg-paper">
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
      <div className="mx-auto flex w-full max-w-6xl flex-1 flex-col md:flex-row md:gap-8 md:px-8 md:py-6">
        <div className="hidden md:block">
          <SellerTabs />
        </div>
        <main className="min-w-0 flex-1 px-4 pb-24 pt-4 md:px-0 md:pb-6 md:pt-0">
          <Outlet />
        </main>
      </div>
      <div className="md:hidden">
        <SellerTabs mobileBar />
      </div>
    </div>
  )
}
