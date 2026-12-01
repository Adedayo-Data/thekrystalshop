import { useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { listActivity, listDisputes, listSources, listPayouts, markPayoutPaid, resolveDispute, unlockPin } from '../api/admin'
import { ApiError } from '../api/client'
import Button from '../components/Button'
import Card from '../components/Card'
import ConfirmDialog from '../components/ConfirmDialog'
import EmptyState from '../components/EmptyState'
import ErrorState from '../components/ErrorState'
import Field from '../components/Field'
import LoadingState from '../components/LoadingState'
import { deliveryUrl } from '../lib/cloudinary'
import { messageFor } from '../lib/errors'
import { formatNaira } from '../lib/money'
import tokenStore from '../lib/tokenStore'
import { usePolledAsync } from '../lib/usePolledAsync'
import type { DisputeView, PayoutQueueItem } from '../types/api'

const shortId = (id: string) => id.slice(0, 8).toUpperCase()

const REASONS: Record<string, string> = {
  NOT_DELIVERED_OR_DELAYED: 'Not delivered or delayed',
  NOT_AS_DESCRIBED: 'Not as described',
  DAMAGED: 'Damaged',
  OTHER: 'Something else',
}

const STATUSES: Record<string, string> = {
  OPEN: 'Open',
  RESOLVED_REFUND: 'Refunded to buyer',
  RESOLVED_RELEASE: 'Released to seller',
}

function errText(err: unknown): string {
  return err instanceof ApiError ? messageFor(err) : 'Something went wrong. Try again.'
}

type Pending =
  | { kind: 'pay'; item: PayoutQueueItem }
  | { kind: 'refund'; item: DisputeView }
  | { kind: 'release'; item: DisputeView }
  | { kind: 'unlock'; orderId: string }

export default function AdminPage() {
  const navigate = useNavigate()
  const payouts = usePolledAsync(() => listPayouts())
  const disputes = usePolledAsync(() => listDisputes())
  const activity = usePolledAsync(() => listActivity())
  const sources = usePolledAsync(() => listSources())
  const [refs, setRefs] = useState<Record<string, string>>({})
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({})
  const [pending, setPending] = useState<Pending | null>(null)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState<{ text: string; ok: boolean } | null>(null)
  const [unlockId, setUnlockId] = useState('')
  const [unlockError, setUnlockError] = useState('')

  const setRef = (key: string, value: string) => {
    setRefs((r) => ({ ...r, [key]: value }))
    setFieldErrors((e) => ({ ...e, [key]: '' }))
  }

  const logout = () => {
    tokenStore.clearAdmin()
    navigate('/admin/login', { replace: true })
  }

  const reloadAll = () => {
    payouts.reload()
    disputes.reload()
  }

  // Opens a confirmation after checking the reference where one is needed.
  const askPay = (item: PayoutQueueItem) => {
    const key = `pay:${item.orderId}`
    if (!(refs[key] ?? '').trim()) {
      setFieldErrors((e) => ({ ...e, [key]: 'Enter the bank transfer reference' }))
      return
    }
    setPending({ kind: 'pay', item })
  }

  const askRefund = (item: DisputeView) => {
    const key = `refund:${item.id}`
    if (!(refs[key] ?? '').trim()) {
      setFieldErrors((e) => ({ ...e, [key]: 'Enter the refund transfer reference' }))
      return
    }
    setPending({ kind: 'refund', item })
  }

  const askUnlock = () => {
    if (!unlockId.trim()) {
      setUnlockError('Enter the order id')
      return
    }
    setUnlockError('')
    setPending({ kind: 'unlock', orderId: unlockId.trim() })
  }

  const confirm = async () => {
    if (!pending || busy) return
    setBusy(true)
    setMessage(null)
    try {
      if (pending.kind === 'pay') {
        const key = `pay:${pending.item.orderId}`
        await markPayoutPaid(pending.item.orderId, { transferReference: (refs[key] ?? '').trim() })
        setMessage({ text: `Order ${shortId(pending.item.orderId)} marked as paid out.`, ok: true })
        payouts.reload()
      } else if (pending.kind === 'refund') {
        const key = `refund:${pending.item.id}`
        await resolveDispute(pending.item.id, {
          decision: 'REFUND',
          refundTransferReference: (refs[key] ?? '').trim(),
        })
        setMessage({ text: 'Buyer refund recorded.', ok: true })
        disputes.reload()
      } else if (pending.kind === 'release') {
        await resolveDispute(pending.item.id, { decision: 'RELEASE' })
        setMessage({ text: 'Order released to the seller.', ok: true })
        disputes.reload()
        payouts.reload()
      } else {
        await unlockPin(pending.orderId)
        setMessage({ text: `PIN unlocked for order ${shortId(pending.orderId)}.`, ok: true })
        setUnlockId('')
      }
    } catch (err) {
      if (
        err instanceof ApiError &&
        (err.code === 'TRANSFER_REFERENCE_CONFLICT' || err.code === 'DISPUTE_ALREADY_RESOLVED')
      ) {
        reloadAll()
      }
      setMessage({ text: errText(err), ok: false })
    } finally {
      setBusy(false)
      setPending(null)
    }
  }

  let dialog = { title: '', text: '', label: 'Confirm' }
  if (pending?.kind === 'pay') {
    dialog = {
      title: 'Mark as paid out?',
      text: `Order ${shortId(pending.item.orderId)}: ${formatNaira(pending.item.payoutKobo)} sent by bank transfer with the reference you entered.`,
      label: 'Yes, mark paid',
    }
  } else if (pending?.kind === 'refund') {
    dialog = {
      title: 'Refund the buyer?',
      text: `Order ${shortId(pending.item.orderId)}: you have sent the money back to the buyer. This cannot be undone.`,
      label: 'Yes, refund buyer',
    }
  } else if (pending?.kind === 'release') {
    dialog = {
      title: 'Release to the seller?',
      text: `Order ${shortId(pending.item.orderId)} goes to the payout queue. This cannot be undone.`,
      label: 'Yes, release to seller',
    }
  } else if (pending?.kind === 'unlock') {
    dialog = {
      title: 'Unlock this PIN?',
      text: `Order ${shortId(pending.orderId)} gets 5 more PIN tries.`,
      label: 'Yes, unlock',
    }
  }

  return (
    <main className="mx-auto flex max-w-5xl flex-col gap-6 p-4">
      <header className="flex items-center justify-between gap-2">
        <h1 className="text-2xl font-bold">Admin</h1>
        <div className="flex gap-2">
          <Link
            to="/admin/email"
            className="inline-flex min-h-12 items-center rounded-full border-2 border-ink bg-card px-6 font-bold"
          >
            Email sellers
          </Link>
          <Button variant="secondary" onClick={logout}>
            Log out
          </Button>
        </div>
      </header>

      {message ? (
        <p
          role={message.ok ? 'status' : 'alert'}
          className={`rounded-card border-2 p-3 text-sm font-bold ${
            message.ok ? 'border-trust bg-trust-wash text-trust' : 'border-danger bg-danger-wash text-danger'
          }`}
        >
          {message.text}
        </p>
      ) : null}

      <section className="flex flex-col gap-3" aria-labelledby="sources-h">
        <h2 id="sources-h" className="text-xl font-bold">
          Signups by source
        </h2>
        <p className="text-sm text-ink-soft">
          Sellers grouped by the ?ref= tag in the link they signed up from, for example kiosq link ending in
          ?ref=ada. Each column counts sellers.
        </p>
        {sources.state.status === 'loading' ? <LoadingState message="Loading sources" /> : null}
        {sources.state.status === 'error' ? (
          <ErrorState error={sources.state.error} onRetry={sources.reload} />
        ) : null}
        {sources.state.status === 'ready' && sources.state.data.length === 0 ? (
          <EmptyState title="No signups yet" text="Sellers show here once they sign up." />
        ) : null}
        {sources.state.status === 'ready' && sources.state.data.length > 0 ? (
          <div className="overflow-x-auto rounded-card border-2 border-ink bg-card">
            <table className="w-full min-w-[560px] text-left text-sm">
              <thead>
                <tr className="border-b-2 border-ink bg-paper">
                  <th className="p-2">Source</th>
                  <th className="p-2 text-center">Signed up</th>
                  <th className="p-2 text-center">Added a product</th>
                  <th className="p-2 text-center">Got visitors</th>
                  <th className="p-2 text-center">Paid order</th>
                  <th className="p-2 text-center">Completed deal</th>
                </tr>
              </thead>
              <tbody>
                {sources.state.data.map((r) => (
                  <tr key={r.source} className="border-b border-rule">
                    <td className="p-2 font-bold">{r.source}</td>
                    <td className="p-2 text-center font-bold">{r.signups}</td>
                    <td className="p-2 text-center">{r.withProduct}</td>
                    <td className="p-2 text-center">{r.withVisits}</td>
                    <td className="p-2 text-center">{r.withPaidOrder}</td>
                    <td className="p-2 text-center">{r.withCompletedDeal}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : null}
      </section>

      <section className="flex flex-col gap-3" aria-labelledby="activity-h">
        <h2 id="activity-h" className="text-xl font-bold">
          Link activity
        </h2>
        <p className="text-sm text-ink-soft">
          Anonymous visitors who opened a product link, and how many tapped Buy. Orders are all time. Visits from
          logged-in sellers are not counted.
        </p>
        {activity.state.status === 'loading' ? <LoadingState message="Loading link activity" /> : null}
        {activity.state.status === 'error' ? (
          <ErrorState error={activity.state.error} onRetry={activity.reload} />
        ) : null}
        {activity.state.status === 'ready' && activity.state.data.length === 0 ? (
          <EmptyState title="No products yet" text="Products show here once sellers add them." />
        ) : null}
        {activity.state.status === 'ready' && activity.state.data.length > 0 ? (
          <div className="overflow-x-auto rounded-card border-2 border-ink bg-card">
            <table className="w-full min-w-[720px] text-left text-sm">
              <thead>
                <tr className="border-b-2 border-ink bg-paper">
                  <th rowSpan={2} className="p-2">Store and product</th>
                  <th colSpan={3} className="p-2 text-center">Visitors</th>
                  <th colSpan={3} className="p-2 text-center">Buy taps</th>
                  <th rowSpan={2} className="p-2 text-center">Orders</th>
                  <th rowSpan={2} className="p-2 text-center">Paid</th>
                </tr>
                <tr className="border-b-2 border-ink bg-paper text-xs">
                  <th className="p-2 text-center">24h</th>
                  <th className="p-2 text-center">7d</th>
                  <th className="p-2 text-center">All</th>
                  <th className="p-2 text-center">24h</th>
                  <th className="p-2 text-center">7d</th>
                  <th className="p-2 text-center">All</th>
                </tr>
              </thead>
              <tbody>
                {activity.state.data.map((r) => (
                  <tr key={r.productId} className="border-b border-rule">
                    <td className="p-2">
                      <span className="block font-bold">{r.productName}</span>
                      <span className="text-xs text-ink-soft">{r.storeName}</span>
                    </td>
                    <td className="p-2 text-center">{r.visitors24h}</td>
                    <td className="p-2 text-center">{r.visitors7d}</td>
                    <td className="p-2 text-center font-bold">{r.visitorsAll}</td>
                    <td className="p-2 text-center">{r.buyTaps24h}</td>
                    <td className="p-2 text-center">{r.buyTaps7d}</td>
                    <td className="p-2 text-center font-bold">{r.buyTapsAll}</td>
                    <td className="p-2 text-center">{r.ordersCreated}</td>
                    <td className="p-2 text-center font-bold">{r.ordersPaid}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : null}
      </section>

      <section className="flex flex-col gap-3" aria-labelledby="payouts-h">
        <h2 id="payouts-h" className="text-xl font-bold">
          Payout queue
        </h2>
        {payouts.state.status === 'loading' ? <LoadingState message="Loading payouts" /> : null}
        {payouts.state.status === 'error' ? (
          <ErrorState error={payouts.state.error} onRetry={payouts.reload} />
        ) : null}
        {payouts.state.status === 'ready' && payouts.state.data.length === 0 ? (
          <EmptyState title="Nothing to pay" text="No orders are waiting for payout." />
        ) : null}
        {payouts.state.status === 'ready'
          ? payouts.state.data.map((item) => {
              const key = `pay:${item.orderId}`
              const hasBank = item.bankName && item.accountNumber && item.accountName
              return (
                <Card key={item.orderId} className="flex flex-col gap-2">
                  <p className="font-bold">Order {shortId(item.orderId)}</p>
                  <p>Payout: {formatNaira(item.payoutKobo)}</p>
                  <p className="text-sm text-ink-soft">Seller fee: {formatNaira(item.sellerFeeKobo)}</p>
                  <p className="text-sm">
                    {hasBank
                      ? `${item.bankName}, ${item.accountNumber}, ${item.accountName}`
                      : 'No bank details yet'}
                  </p>
                  <Field
                    label="Transfer reference"
                    value={refs[key] ?? ''}
                    maxLength={100}
                    error={fieldErrors[key]}
                    onChange={(e) => setRef(key, e.target.value)}
                  />
                  <Button onClick={() => askPay(item)} disabled={busy}>
                    Mark as paid
                  </Button>
                </Card>
              )
            })
          : null}
      </section>

      <section className="flex flex-col gap-3" aria-labelledby="disputes-h">
        <h2 id="disputes-h" className="text-xl font-bold">
          Disputes
        </h2>
        {disputes.state.status === 'loading' ? <LoadingState message="Loading disputes" /> : null}
        {disputes.state.status === 'error' ? (
          <ErrorState error={disputes.state.error} onRetry={disputes.reload} />
        ) : null}
        {disputes.state.status === 'ready' && disputes.state.data.length === 0 ? (
          <EmptyState title="No disputes" text="Nobody has reported an issue." />
        ) : null}
        {disputes.state.status === 'ready'
          ? disputes.state.data.map((d) => {
              const key = `refund:${d.id}`
              return (
                <Card key={d.id} className="flex flex-col gap-2">
                  <p className="font-bold">Order {shortId(d.orderId)}</p>
                  <p className="text-sm font-bold">{STATUSES[d.status] ?? d.status}</p>
                  <p>Reason: {REASONS[d.reason] ?? d.reason}</p>
                  {d.note ? <p className="text-sm">Note: {d.note}</p> : null}
                  {d.photoUrls.length > 0 ? (
                    <div className="flex flex-wrap gap-2">
                      {d.photoUrls.map((url) => (
                        <img
                          key={url}
                          src={deliveryUrl(url, 160)}
                          alt="Issue photo"
                          loading="lazy"
                          className="size-20 rounded-input border-2 border-ink object-cover"
                        />
                      ))}
                    </div>
                  ) : null}
                  {d.status === 'OPEN' ? (
                    <>
                      <Field
                        label="Refund transfer reference"
                        hint="Needed only to refund the buyer"
                        value={refs[key] ?? ''}
                        maxLength={100}
                        error={fieldErrors[key]}
                        onChange={(e) => setRef(key, e.target.value)}
                      />
                      <Button variant="danger" onClick={() => askRefund(d)} disabled={busy}>
                        Refund buyer
                      </Button>
                      <Button
                        variant="secondary"
                        onClick={() => setPending({ kind: 'release', item: d })}
                        disabled={busy}
                      >
                        Release to seller
                      </Button>
                    </>
                  ) : d.refundTransferReference ? (
                    <p className="text-sm text-ink-soft">Refund reference: {d.refundTransferReference}</p>
                  ) : null}
                </Card>
              )
            })
          : null}
      </section>

      <section aria-labelledby="unlock-h">
        <Card className="flex flex-col gap-2">
          <h2 id="unlock-h" className="text-xl font-bold">
            Unlock a PIN
          </h2>
          <p className="text-sm text-ink-soft">For an order locked after 5 wrong PIN tries.</p>
          <Field
            label="Order id"
            value={unlockId}
            error={unlockError}
            onChange={(e) => {
              setUnlockId(e.target.value)
              setUnlockError('')
            }}
          />
          <Button onClick={askUnlock} disabled={busy}>
            Unlock PIN
          </Button>
        </Card>
      </section>

      <ConfirmDialog
        open={pending !== null}
        title={dialog.title}
        text={dialog.text}
        confirmLabel={dialog.label}
        loading={busy}
        onConfirm={confirm}
        onCancel={() => {
          if (!busy) setPending(null)
        }}
      />
    </main>
  )
}
