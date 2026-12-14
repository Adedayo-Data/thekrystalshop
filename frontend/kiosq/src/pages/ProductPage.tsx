import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router'
import { getPublicProduct, listSellerProducts } from '../api/products'
import type { SellerProduct } from '../types/api'
import Button from '../components/Button'
import Card from '../components/Card'
import CheckoutSheet from '../components/CheckoutSheet'
import EmptyState from '../components/EmptyState'
import ErrorState from '../components/ErrorState'
import Icon from '../components/Icon'
import MoneyLines from '../components/MoneyLines'
import LoadingState from '../components/LoadingState'
import Logo from '../components/Logo'
import ProductImage from '../components/ProductImage'
import ShareSheet from '../components/ShareSheet'
import { SITE_HOST, SITE_URL, SUPPORT_EMAIL } from '../lib/config'
import { deliveryUrl } from '../lib/cloudinary'
import { nairaForSchema, useSeo } from '../lib/useSeo'
import { formatNaira } from '../lib/money'
import { trackEvent } from '../lib/tracking'
import { ensureSellerSession } from '../api/client'
import { getSessionStatus, hasSessionHint } from '../lib/session'
import { useAsync } from '../lib/useAsync'

/**
 * Returns the seller's own product when the list contains the id. Any failure
 * (or no seller session) gives null, which means the buyer view. The JWT is
 * never decoded here; the server decides by what it returns.
 */
async function findOwnProduct(id: string): Promise<SellerProduct | null> {
  if (!hasSessionHint()) return null
  try {
    await ensureSellerSession()
    if (getSessionStatus() !== 'signedIn') return null
    const list = await listSellerProducts()
    return list.find((p) => p.id === id) ?? null
  } catch {
    return null
  }
}

export default function ProductPage() {
  const { productId = '' } = useParams()
  const [checkoutOpen, setCheckoutOpen] = useState(false)
  const [shareOpen, setShareOpen] = useState(false)

  const { state, reload } = useAsync(() => getPublicProduct(productId), [productId])
  const owner = useAsync(() => findOwnProduct(productId), [productId])
  const productLoaded = state.status === 'ready'
  const seoProduct = state.status === 'ready' ? state.data : null
  const seoStore = seoProduct?.sellerStoreName
  const seoPrice = seoProduct ? formatNaira(seoProduct.priceKobo) : ''
  useSeo({
    title: seoProduct ? `${seoProduct.name}, ${seoPrice}${seoStore ? ` | ${seoStore}` : ''} on Kiosq` : 'Product on Kiosq',
    description: seoProduct
      ? `${(seoProduct.description ?? '').replace(/\s+/g, ' ').trim().slice(0, 110) || seoProduct.name} ${seoPrice}. Pay safe with Kiosq: your money is held safely until your order arrives.`.slice(0, 155)
      : 'Buy safely on Kiosq. Your money is held safely until your order arrives.',
    path: `/p/${productId}`,
    image: seoProduct ? deliveryUrl(seoProduct.imageUrl, 1200) : undefined,
    noindex: state.status === 'error',
    jsonLd: seoProduct
      ? {
          '@context': 'https://schema.org',
          '@type': 'Product',
          name: seoProduct.name,
          description: seoProduct.description ?? seoProduct.name,
          image: deliveryUrl(seoProduct.imageUrl, 1200),
          ...(seoStore ? { brand: { '@type': 'Brand', name: seoStore } } : {}),
          offers: {
            '@type': 'Offer',
            url: `${SITE_URL}/p/${productId}`,
            priceCurrency: 'NGN',
            price: nairaForSchema(seoProduct.priceKobo),
            availability: 'https://schema.org/InStock',
          },
        }
      : undefined,
  })
  useEffect(() => {
    if (productLoaded) trackEvent(productId, 'VIEW')
  }, [productId, productLoaded])

  let body
  if (state.status === 'loading') {
    body = <LoadingState message="Loading product" />
  } else if (state.status === 'error') {
    body =
      state.error.status === 404 || state.error.code === 'PRODUCT_NOT_FOUND' ? (
        <EmptyState
          title="Product not found"
          text="This link may be wrong, or the seller has removed the product."
        />
      ) : (
        <ErrorState error={state.error} onRetry={reload} />
      )
  } else {
    const product = state.data
    const ownProduct = owner.state.status === 'ready' ? owner.state.data : null
    body = (
      <div className="grid gap-6 md:grid-cols-2 md:items-start md:gap-10">
        <ProductImage url={product.imageUrl} alt={product.name} width={560} priority />
        <div className="flex flex-col gap-4">
        <div className="flex flex-col gap-1">
          <h1 className="text-2xl font-extrabold text-ink">{product.name}</h1>
          <p className="text-2xl font-bold text-ink">{formatNaira(product.priceKobo)}</p>
          {product.sellerStoreName ? (
            <p className="text-base text-ink-soft">Sold by {product.sellerStoreName}</p>
          ) : null}
        </div>
        {product.description ? (
          <p className="whitespace-pre-line text-base text-ink">{product.description}</p>
        ) : null}

        <Card>
          <MoneyLines
            itemPriceKobo={product.priceKobo}
            buyerFeeKobo={product.buyerFeeKobo}
            totalKobo={product.totalKobo}
          />
        </Card>

        <Card className="flex flex-col gap-2">
          <h2 className="flex items-center gap-2 text-lg font-bold text-trust">
            <Icon name="shield" />
            Pay safe with Kiosq
          </h2>
          <p className="text-base text-ink">
            Your money is held in escrow until you confirm delivery. You get a 4-digit
            delivery PIN after you pay. Give it to the delivery person only when you have
            your item.
          </p>
          <p className="text-base text-ink-soft">
            After delivery you have 24 hours to check your item and report any problem.
          </p>
          <p
            role="note"
            className="flex items-start gap-2 rounded-input border-2 border-warn bg-warn-wash p-3 text-sm font-semibold text-ink"
          >
            <Icon name="warning" className="mt-0.5 shrink-0 text-warn" />
            <span>
              Before you pay, check the bar at the top of your browser and make sure it says {SITE_HOST}.
              Kiosq will never ask you to pay on any other website.
            </span>
          </p>
        </Card>

        {owner.state.status === 'loading' ? null : ownProduct ? (
          <div className="flex flex-col gap-3">
            <p className="text-sm font-bold text-ink-soft">This is your product</p>
            <Link
              to={`/app/products/${encodeURIComponent(ownProduct.id)}`}
              className="inline-flex min-h-12 items-center justify-center rounded-full border-2 border-ink bg-card px-6 py-2 text-base font-bold text-ink"
            >
              Edit
            </Link>
            <Button variant="whatsapp" onClick={() => setShareOpen(true)}>
              Share
            </Button>
            <ShareSheet
              products={[ownProduct]}
              open={shareOpen}
              onClose={() => setShareOpen(false)}
            />
          </div>
        ) : (
          <div className="flex flex-col gap-3">
            <Button
              onClick={() => {
                trackEvent(product.id, 'BUY_TAP')
                setCheckoutOpen(true)
              }}
            >
              Buy
            </Button>
            <CheckoutSheet
              product={product}
              open={checkoutOpen}
              onClose={() => setCheckoutOpen(false)}
            />
          </div>
        )}
        </div>
      </div>
    )
  }

  return (
    <main className="mx-auto flex w-full max-w-md flex-col gap-4 px-4 py-4 md:max-w-5xl md:px-8 md:py-8">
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
