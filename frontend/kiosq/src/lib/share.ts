import type { SellerProduct } from '../types/api'
import { deliveryUrl } from './cloudinary'
import { STICKER_LABEL } from './config'
import { formatNaira } from './money'

export type ShareOutcome = 'shared' | 'fallback-opened' | 'caption-only' | 'cancelled'

/** Only these fields may reach a caption or sticker. The floor price is never copied. */
export type ShareableProduct = {
  id: string
  name: string
  imageUrl: string
  askingPriceKobo: number
}

export function productLink(origin: string, productId: string): string {
  return `${origin}/p/${productId}`
}

export function buildCaption(
  p: { name: string; askingPriceKobo: number },
  link: string,
): string {
  return `${p.name}\n${formatNaira(p.askingPriceKobo)}\nPay safe with Kiosq: your money is held in escrow until you confirm delivery.\n${link}`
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

/** Draws the product photo with the STICKER_LABEL pill bottom-right. Exports JPEG at 0.85. */
export async function renderSticker(imageUrl: string): Promise<Blob> {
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

  const fontSize = Math.max(14, Math.round(width * 0.045))
  ctx.font = `700 ${fontSize}px "Plus Jakarta Sans", sans-serif`
  ctx.textBaseline = 'middle'
  const padX = fontSize * 0.9
  const pillH = fontSize * 2.1
  const pillW = ctx.measureText(STICKER_LABEL).width + padX * 2
  const margin = Math.round(width * 0.03)
  const x = width - pillW - margin
  const y = height - pillH - margin
  ctx.fillStyle = '#0A0A0A'
  ctx.beginPath()
  ctx.roundRect(x, y, pillW, pillH, pillH / 2)
  ctx.fill()
  ctx.fillStyle = '#FFFFFF'
  ctx.fillText(STICKER_LABEL, x + padX, y + pillH / 2)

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
 * Shares an already built image plus caption. Shared by single and bulk (collage) sharing.
 * Pass a null image to share the caption only.
 */
export async function shareImageWithCaption(
  image: Blob | null,
  filename: string,
  caption: string,
): Promise<ShareOutcome> {
  if (!image) {
    openWhatsApp(caption)
    return 'caption-only'
  }
  const file = new File([image], filename, { type: 'image/jpeg' })
  if (typeof navigator.canShare === 'function' && navigator.canShare({ files: [file] })) {
    try {
      await navigator.share({ files: [file], text: caption })
      return 'shared'
    } catch (e) {
      if (e instanceof DOMException && e.name === 'AbortError') return 'cancelled'
      // Any other share failure: fall through to download plus WhatsApp text.
    }
  }
  download(image, filename)
  openWhatsApp(caption)
  return 'fallback-opened'
}

/** Shares one product. The optional caption is the seller's edited text. */
export async function shareProduct(
  p: SellerProduct,
  caption?: string,
): Promise<ShareOutcome> {
  const safe: ShareableProduct = {
    id: p.id,
    name: p.name,
    imageUrl: p.imageUrl,
    askingPriceKobo: p.askingPriceKobo,
  }
  const link = productLink(window.location.origin, safe.id)
  const text = withLink(caption ?? buildCaption(safe, link), link)
  const image = await renderSticker(safe.imageUrl).catch(() => null)
  return shareImageWithCaption(image, `kiosq-${safe.id}.jpg`, text)
}
