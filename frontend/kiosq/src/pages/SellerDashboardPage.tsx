import { useState } from 'react'
import { Link } from 'react-router'
import Button from '../components/Button'
import { SITE_HOST } from '../lib/config'
import { getDashboard, getProfile, listOrders } from '../api/seller'
import { listSellerProducts } from '../api/products'
import Card from '../components/Card'
import EmptyState from '../components/EmptyState'
import ErrorState from '../components/ErrorState'
import Icon from '../components/Icon'
import LoadingState from '../components/LoadingState'
import ProductImage from '../components/ProductImage'
import StatusBadge from '../components/StatusBadge'
import { usePolledAsync } from '../lib/usePolledAsync'
import { formatNaira } from '../lib/money'

const LATEST_COUNT = 4

/** The seller's store name and shareable link. The greeting above it still uses their own name. */
function StoreCard({ storeName, storeSlug }: { storeName: string; storeSlug: string }) {
  const [copied, setCopied] = useState(false)
  const shown = `${SITE_HOST}/s/${storeSlug}`
  const link = `${window.location.origin}/s/${storeSlug}`
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(link)
      setCopied(true)
      window.setTimeout(() => setCopied(false), 2000)
    } catch {
      setCopied(false)
    }
  }
  return (
    <Card className="flex flex-col gap-2 border-trust bg-trust-wash">
      <p className="flex items-center gap-2 font-bold text-trust">
        <Icon name="shield" />
        {storeName}
      </p>
      <p className="break-all text-sm font-semibold text-ink">{shown}</p>
      <p className="text-sm text-ink-soft">Share this link so buyers can see all your products.</p>
      <Button variant="secondary" onClick={copy} className="self-start">
        <Icon name={copied ? 'check' : 'copy'} />
        {copied ? 'Copied!' : 'Copy store link'}
      </Button>
    </Card>
  )
}

function newestFirst<T extends { createdAt: string }>(items: T[]): T[] {
  return [...items].sort((a, b) => b.createdAt.localeCompare(a.createdAt)).slice(0, LATEST_COUNT)
}

function NumberCard({ label, value }: { label: string; value: string }) {
  return (
    <Card>
      <p className="text-sm font-semibold text-ink-soft">{label}</p>
      <p className="mt-1 text-2xl font-extrabold text-ink">{value}</p>
    </Card>
  )
}

export default function SellerDashboardPage() {
  const { state, reload } = usePolledAsync(
    () =>
      Promise.all([getDashboard(), getProfile(), listSellerProducts(), listOrders()]).then(
        ([dashboard, profile, products, orders]) => ({ dashboard, profile, products, orders }),
      ),
  )

  if (state.status === 'loading') return <LoadingState message="Loading your dashboard" />
  if (state.status === 'error') return <ErrorState error={state.error} onRetry={reload} />

  const { dashboard, profile, products, orders } = state.data
  const hasBank = Boolean(profile.bankName && profile.accountNumber && profile.accountName)
  const showBankReminder = dashboard.availablePayoutKobo > 0 && !hasBank
  const latestProducts = newestFirst(products)
  const latestOrders = newestFirst(orders)

  return (
    <div className="flex flex-col gap-5">
      <h1 className="text-2xl font-extrabold text-ink md:text-3xl">Hi, {profile.fullName}</h1>
      {dashboard.paidOrderCount > 0 ? (
        <Link
          to="/app/orders"
          role="status"
          className="flex items-center gap-3 rounded-card border-2 border-ink bg-kiosq-green p-4 text-black hard-offset"
        >
          <Icon name="check" className="shrink-0" />
          <span className="flex flex-col">
            <span className="text-lg font-extrabold">Paid order ready to ship</span>
            <span className="text-sm font-semibold">
              {dashboard.paidOrderCount === 1
                ? 'A buyer has paid. The money is held in escrow. Tap to see the order.'
                : `${dashboard.paidOrderCount} buyers have paid. The money is held in escrow. Tap to see the orders.`}
            </span>
          </span>
        </Link>
      ) : null}
      <StoreCard storeName={profile.storeName} storeSlug={profile.storeSlug ?? profile.id} />

      {showBankReminder ? (
        <div
          role="status"
          className="flex flex-col gap-2 rounded-card border-2 border-warn bg-warn-wash p-4"
        >
          <p className="flex items-center gap-2 text-base font-bold text-ink">
            <Icon name="warning" size={20} className="text-warn" />
            Add your bank details to get paid
          </p>
          <Link to="/app/profile" className="text-base font-bold text-ink underline">
            Go to profile
          </Link>
        </div>
      ) : null}

      <section aria-label="Summary" className="grid grid-cols-2 gap-3 lg:grid-cols-4">
        <NumberCard label="In escrow" value={formatNaira(dashboard.lockedInEscrowKobo)} />
        <NumberCard label="Waiting for payout" value={formatNaira(dashboard.availablePayoutKobo)} />
        <NumberCard label="Orders waiting for a PIN" value={String(dashboard.awaitingPinCount)} />
        <NumberCard label="Deals completed" value={String(dashboard.dealsCompletedCount)} />
      </section>

      <section aria-label="Latest products" className="flex flex-col gap-3">
        <div className="flex items-center justify-between">
          <h2 className="text-lg font-bold text-ink">Latest products</h2>
          <Link to="/app/products" className="text-base font-bold text-ink underline">
            See all
          </Link>
        </div>
        {latestProducts.length === 0 ? (
          <EmptyState
            title="No products yet"
            text="Add your first product to get a link to share."
            action={{ label: 'Add products', to: '/app/products/new' }}
          />
        ) : (
          <ul className="grid grid-cols-2 gap-3 md:grid-cols-4">
            {latestProducts.map((p) => (
              <li key={p.id}>
                <Link to={`/p/${p.id}`} className="flex flex-col gap-1">
                  <ProductImage url={p.imageUrl} alt={p.name} width={180} />
                  <span className="truncate text-base font-bold text-ink">{p.name}</span>
                  <span className="text-sm font-semibold text-ink-soft">
                    {formatNaira(p.askingPriceKobo)}
                  </span>
                </Link>
              </li>
            ))}
          </ul>
        )}
      </section>

      <section aria-label="Latest orders" className="flex flex-col gap-3">
        <div className="flex items-center justify-between">
          <h2 className="text-lg font-bold text-ink">Latest orders</h2>
          <Link to="/app/orders" className="text-base font-bold text-ink underline">
            See all
          </Link>
        </div>
        {latestOrders.length === 0 ? (
          <EmptyState title="No orders yet" text="Orders show here once a buyer pays." />
        ) : (
          <ul className="flex flex-col gap-3">
            {latestOrders.map((o) => (
              <li key={o.orderId}>
                <Link to={`/app/orders/${o.orderId}`} className="block">
                  <Card className="flex flex-col gap-2">
                    <div className="flex items-center justify-between gap-2">
                      <span className="truncate text-base font-bold text-ink">{o.productName}</span>
                      <span className="text-base font-bold text-ink">{formatNaira(o.totalKobo)}</span>
                    </div>
                    <StatusBadge state={o.state} />
                  </Card>
                </Link>
              </li>
            ))}
          </ul>
        )}
      </section>

      <p className="text-center text-sm text-ink-soft">
        Need help? <Link to="/contact" className="font-bold text-ink underline">Message us</Link>
      </p>
    </div>
  )
}
