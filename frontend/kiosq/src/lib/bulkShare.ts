import type { SellerProduct } from '../types/api'
import { renderClosingCard } from './closingCard'
import { renderCollage } from './collage'
import { renderSticker } from './share'

export type PreparedItem = { blob: Blob; filename: string }

export type Prepared = {
  items: PreparedItem[]
  /** Pictures that could not be made and were left out. */
  skipped: number
  /** The collage on its own, for the preview. Null when it could not be made. */
  collage: Blob | null
}

/** A share with more products than this ends with the closing card. */
export const CLOSING_CARD_ABOVE = 4
const CONCURRENCY = 3

/**
 * Builds every picture of a bulk share before the seller taps Share, because phones only allow sharing for a few
 * seconds after a tap. Order: the collage (4 products), each product's own picture, then the closing card for large
 * shares. At most 3 pictures are made at a time so low-memory phones keep up. A picture that fails is skipped.
 */
export async function prepareBulkShare(
  products: SellerProduct[],
  collageProducts: SellerProduct[],
  storeName: string,
  storeSlug: string | null | undefined,
  onProgress: (done: number, total: number) => void,
  isCancelled: () => boolean,
): Promise<Prepared> {
  const wantsClosing = products.length > CLOSING_CARD_ABOVE
  const total = 1 + products.length + (wantsClosing ? 1 : 0)
  let done = 0
  const tick = () => {
    done += 1
    onProgress(done, total)
  }
  onProgress(0, total)

  const collage = await renderCollage(collageProducts.map((p) => p.imageUrl), storeSlug).catch(() => null)
  tick()

  const singles: (Blob | null)[] = new Array(products.length).fill(null)
  let next = 0
  const worker = async () => {
    while (!isCancelled()) {
      const i = next++
      if (i >= products.length) return
      singles[i] = await renderSticker(products[i].imageUrl, storeSlug).catch(() => null)
      tick()
    }
  }
  await Promise.all(Array.from({ length: Math.min(CONCURRENCY, products.length) }, worker))

  let closing: Blob | null = null
  if (wantsClosing && !isCancelled()) {
    closing = await renderClosingCard(storeName, storeSlug).catch(() => null)
    tick()
  }

  const items: PreparedItem[] = []
  if (collage) items.push({ blob: collage, filename: 'kiosq-collage.jpg' })
  singles.forEach((blob, i) => {
    if (blob) items.push({ blob, filename: `kiosq-${products[i].id}.jpg` })
  })
  if (closing) items.push({ blob: closing, filename: 'kiosq-all-items.jpg' })

  const expected = 1 + products.length + (wantsClosing ? 1 : 0)
  return { items, skipped: expected - items.length, collage }
}
