import type { SellerProduct } from '../types/api'
import { deliveryUrl } from './cloudinary'
import { productLink, renderSticker, shareFilesWithCaption, shareProduct } from './share'
import { drawWatermark } from './watermark'
import type { ShareOutcome } from './share'

export type Rect = { x: number; y: number; w: number; h: number }

export const COLLAGE_GAP = 4
export const COLLAGE_MAX = 4
const PAPER = '#FAFAFA'
const MAX_BYTES = 1_000_000
const QUALITIES = [0.85, 0.75, 0.65, 0.55, 0.5]
const SIZES = [1080, 900, 720]

/** Tile rectangles for a square canvas: 2 = split, 3 = 1 large + 2 small, 4 = 2x2. */
export function layoutFor(count: 2 | 3 | 4, size: number): Rect[] {
  const g = COLLAGE_GAP
  const half = (size - g) / 2
  const far = half + g
  if (count === 2) {
    return [
      { x: 0, y: 0, w: half, h: size },
      { x: far, y: 0, w: half, h: size },
    ]
  }
  if (count === 3) {
    return [
      { x: 0, y: 0, w: half, h: size },
      { x: far, y: 0, w: half, h: half },
      { x: far, y: far, w: half, h: half },
    ]
  }
  return [
    { x: 0, y: 0, w: half, h: half },
    { x: far, y: 0, w: half, h: half },
    { x: 0, y: far, w: half, h: half },
    { x: far, y: far, w: half, h: half },
  ]
}

/** Random 4 products with no repeats. */
export function pickFour<T>(items: T[]): T[] {
  const copy = [...items]
  for (let i = copy.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1))
    ;[copy[i], copy[j]] = [copy[j], copy[i]]
  }
  return copy.slice(0, COLLAGE_MAX)
}

function loadImage(url: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image()
    img.crossOrigin = 'anonymous'
    img.onload = () => resolve(img)
    img.onerror = () => reject(new Error('Image could not be loaded'))
    img.src = url
  })
}

function toBlob(canvas: HTMLCanvasElement, quality: number): Promise<Blob> {
  return new Promise((resolve, reject) => {
    canvas.toBlob(
      (b) => (b ? resolve(b) : reject(new Error('Could not export image'))),
      'image/jpeg',
      quality,
    )
  })
}

function drawCover(ctx: CanvasRenderingContext2D, img: HTMLImageElement, r: Rect): void {
  const iw = img.naturalWidth
  const ih = img.naturalHeight
  const scale = Math.max(r.w / iw, r.h / ih)
  const sw = r.w / scale
  const sh = r.h / scale
  ctx.drawImage(img, (iw - sw) / 2, (ih - sh) / 2, sw, sh, r.x, r.y, r.w, r.h)
}

/** Draws 2 to 4 distinct photos as a collage with one sticker. JPEG under 1 MB. */
export async function renderCollage(urls: string[], storeSlug?: string | null): Promise<Blob> {
  const unique = Array.from(new Set(urls)).slice(0, COLLAGE_MAX)
  if (unique.length < 2) throw new Error('A collage needs 2 to 4 different photos')
  const count = unique.length as 2 | 3 | 4
  const images = await Promise.all(unique.map((u) => loadImage(deliveryUrl(u, 1200))))
  if (images.some((i) => !i.naturalWidth || !i.naturalHeight)) {
    throw new Error('Image has no size')
  }
  let last: Blob | null = null
  for (const size of SIZES) {
    const canvas = document.createElement('canvas')
    canvas.width = size
    canvas.height = size
    const ctx = canvas.getContext('2d')
    if (!ctx) throw new Error('Canvas is not available')
    ctx.fillStyle = PAPER
    ctx.fillRect(0, 0, size, size)
    const rects = layoutFor(count, size)
    images.forEach((img, i) => drawCover(ctx, img, rects[i]))
    drawWatermark(ctx, size, size, storeSlug)
    for (const q of QUALITIES) {
      last = await toBlob(canvas, q)
      if (last.size < MAX_BYTES) return last
    }
  }
  if (!last) throw new Error('Could not export image')
  return last
}

/**
 * General caption for 2 to 4 products. It links to the seller's store page, where buyers see all products. The
 * reference is the readable store slug, or the seller id when no slug is known. Never uses the floor price.
 */
export function buildBulkCaption(products: SellerProduct[], origin: string, storeRef?: string | null): string {
  if (storeRef) {
    return `See all my products and pay safe on Kiosq: ${origin}/s/${storeRef}`
  }
  return `Order now as seen:\n${products.map((p) => productLink(origin, p.id)).join('\n')}`
}

/**
 * Shares 1 product as a single watermarked picture, or 2 to 4 as the collage first, then each product's own
 * watermarked picture, in one share so they arrive in that order in WhatsApp.
 */
export async function shareCollage(
  products: SellerProduct[],
  caption?: string,
  storeSlug?: string | null,
): Promise<ShareOutcome> {
  if (products.length === 1) return shareProduct(products[0], caption, storeSlug)
  const chosen = products.slice(0, COLLAGE_MAX)
  const text = caption ?? buildBulkCaption(chosen, window.location.origin, storeSlug)
  const [collage, ...singles] = await Promise.all([
    renderCollage(chosen.map((p) => p.imageUrl), storeSlug).catch(() => null),
    ...chosen.map((p) => renderSticker(p.imageUrl, storeSlug).catch(() => null)),
  ])
  const files: { blob: Blob; filename: string }[] = []
  if (collage) files.push({ blob: collage, filename: 'kiosq-collage.jpg' })
  singles.forEach((blob, i) => {
    if (blob) files.push({ blob, filename: `kiosq-${chosen[i].id}.jpg` })
  })
  return shareFilesWithCaption(files, text)
}
