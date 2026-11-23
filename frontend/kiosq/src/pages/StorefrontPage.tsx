import { Link, useParams } from 'react-router'
import { getStorefront } from '../api/products'
import EmptyState from '../components/EmptyState'
import ErrorState from '../components/ErrorState'
import Icon from '../components/Icon'
import LoadingState from '../components/LoadingState'
import Logo from '../components/Logo'
import ProductImage from '../components/ProductImage'
import { SUPPORT_EMAIL } from '../lib/config'
import { formatNaira } from '../lib/money'
import { useAsync } from '../lib/useAsync'
import { useSeo } from '../lib/useSeo'

/** Public seller page. No login. Shows active products only. */
export default function StorefrontPage() {
  const { storeSlug = '' } = useParams()
  const { state, reload } = useAsync(() => getStorefront(storeSlug), [storeSlug])
  const storeTitle = state.status === 'ready' ? state.data.storeName : null
  const storeKey = state.status === 'ready' ? state.data.storeSlug : storeSlug
  useSeo({
    title: storeTitle ? `${storeTitle} on Kiosq` : 'Store on Kiosq',
    description: storeTitle
      ? `Shop from ${storeTitle}. Pay safe with Kiosq: your money is held safely until your order arrives.`
      : 'Shop on Kiosq. Your money is held safely until your order arrives.',
    path: `/s/${storeKey}`,
    noindex: state.status === 'error',
  })

  let body
  if (state.status === 'loading') {
    body = <LoadingState message="Loading store" />
  } else if (state.status === 'error') {
    body =
      state.error.status === 404 ? (
        <EmptyState title="Store not found" text="This link may be wrong." />
      ) : (
        <ErrorState error={state.error} onRetry={reload} />
      )
  } else {
    const { storeName, products } = state.data
    body = (
      <>
        <div className="flex flex-col gap-2">
          <h1 className="text-2xl font-extrabold md:text-4xl">{storeName}</h1>
          <p className="inline-flex w-fit items-center gap-2 rounded-full border-2 border-trust bg-trust-wash px-3 py-1 text-sm font-bold text-trust">
            <Icon name="shield" />
            Pay safe with Kiosq
          </p>
          <p className="text-base text-ink-soft">
            Your money is held in escrow until you confirm delivery.
          </p>
        </div>
        {products.length === 0 ? (
          <EmptyState title="Nothing here yet" text="This seller has no products to show right now." />
        ) : (
          <ul className="grid grid-cols-2 gap-3 md:grid-cols-3 md:gap-6 lg:grid-cols-4">
            {products.map((p, i) => (
              <li key={p.id}>
                <Link to={`/p/${encodeURIComponent(p.id)}`} className="flex flex-col gap-2">
                  <ProductImage url={p.imageUrl} alt={p.name} width={320} priority={i < 2} />
                  <span className="truncate text-base font-bold">{p.name}</span>
                  <span className="text-base font-extrabold">{formatNaira(p.priceKobo)}</span>
                </Link>
              </li>
            ))}
          </ul>
        )}
      </>
    )
  }

  return (
    <main className="mx-auto flex w-full max-w-md flex-col gap-5 px-4 py-4 md:max-w-6xl md:px-8 md:py-8">
      <header>
        <Logo size="md" />
      </header>
      {body}
      <p className="text-center text-sm text-ink-soft">
        Need help? Write to{' '}
        <a className="font-bold text-ink underline" href={`mailto:${SUPPORT_EMAIL}`}>
          {SUPPORT_EMAIL}
        </a>{' '}
        or{' '}
        <Link to="/contact" className="font-bold text-ink underline">
          send a message
        </Link>
      </p>
    </main>
  )
}
