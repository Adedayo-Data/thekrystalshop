import type { SellerProduct } from '../types/api'
import { deliveryUrl } from './cloudinary'
import { drawWatermark } from './watermark'

export type ShareOutcome = 'shared' | 'partial' | 'too-many' | 'fallback-opened' | 'caption-only' | 'cancelled'

/** Only these fields may reach a caption or sticker. The floor price is never copied. */
export type ShareableProduct = {
  id: string
  name: string
  imageUrl: string
  askingPriceKobo: number
}

/** How many pictures go in one group when a phone refuses the whole share. */
export const SPLIT_GROUP_SIZE = 10

export function productLink(origin: string, productId: string): string {
  return `${origin}/p/${productId}`
}

export function buildCaption(
  _p: { name: string; askingPriceKobo: number },
  link: string,
): string {
  void _p
  return `Order now as seen: ${link}`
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

/** Draws the product photo with the Protected by Kiosq badge bottom-right. Exports JPEG at 0.85. */
export async function renderSticker(imageUrl: string, storeSlug?: string | null): Promise<Blob> {
  const img = await loadImage(deliveryUrl(imageUrl, 1200))
  const width = img.naturalWidth
  const height = img.naturalHeight
  if (!width || !height) throw new Error('Image has no size')
  const canvas = document.createElement('canvas')
  canvas.width = width
  canvas.height = height
  const ctx = canvas.getContext('2d')
  if (!ctx) throw new Error('Canvas is not available')
  ctx.drawImage(img, 0, 0, width, height)
  drawWatermark(ctx, width, height, storeSlug)
  return new Promise((resolve, reject) => {
    canvas.toBlob(
      (b) => (b ? resolve(b) : reject(new Error('Could not export image'))),
      'image/jpeg',
      0.85,
    )
  })
}

function withLink(caption: string, link: string): string {
  return caption.includes(link) ? caption : `${caption}\n${link}`
}

function openWhatsApp(text: string): void {
  window.open(`https://wa.me/?text=${encodeURIComponent(text)}`, '_blank', 'noopener')
}

function download(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 10_000)
}

/**
 * Shares one or more pictures plus a caption. With several files they go in one share, in the order given, so the
 * first becomes the first WhatsApp slide. If the browser refuses several files, only the first is shared and the
 * rest are saved to the phone. If it refuses files entirely, everything is saved and WhatsApp opens with the
 * caption. An empty list shares the caption only.
 */
export async function shareFilesWithCaption(
  items: { blob: Blob; filename: string }[],
  caption: string,
): Promise<ShareOutcome> {
  if (items.length === 0) {
    openWhatsApp(caption)
    return 'caption-only'
  }
  const files = items.map((i) => new File([i.blob], i.filename, { type: 'image/jpeg' }))
  const canShareFiles = (list: File[]) =>
    typeof navigator.canShare === 'function' && navigator.canShare({ files: list })

  if (canShareFiles(files)) {
    try {
      await navigator.share({ files, text: caption })
      return 'shared'
    } catch (e) {
      if (e instanceof DOMException && e.name === 'AbortError') return 'cancelled'
      // Any other share failure: fall through to the fallbacks below.
    }
  }
  // Many pictures refused, but a smaller group works: let the seller send them in groups.
  if (files.length > SPLIT_GROUP_SIZE && canShareFiles(files.slice(0, SPLIT_GROUP_SIZE))) {
    return 'too-many'
  }
  if (files.length > 1 && canShareFiles([files[0]])) {
    try {
      await navigator.share({ files: [files[0]], text: caption })
      items.slice(1).forEach((i) => download(i.blob, i.filename))
      return 'partial'
    } catch (e) {
      if (e instanceof DOMException && e.name === 'AbortError') return 'cancelled'
    }
  }
  items.forEach((i) => download(i.blob, i.filename))
  openWhatsApp(caption)
  return 'fallback-opened'
}

/** Shares one product. The optional caption is the seller's edited text. */
export async function shareProduct(
  p: SellerProduct,
  caption?: string,
  storeSlug?: string | null,
): Promise<ShareOutcome> {
  const safe: ShareableProduct = {
    id: p.id,
    name: p.name,
    imageUrl: p.imageUrl,
    askingPriceKobo: p.askingPriceKobo,
  }
  const link = productLink(window.location.origin, safe.id)
  const text = withLink(caption ?? buildCaption(safe, link), link)
  const image = await renderSticker(safe.imageUrl, storeSlug).catch(() => null)
  return shareFilesWithCaption(image ? [{ blob: image, filename: `kiosq-${safe.id}.jpg` }] : [], text)
}
