import { drawWatermark, shortStoreLink } from './watermark'

const SIZE = 1080
const FONT = '"Plus Jakarta Sans", sans-serif'

/** Shrinks the font until the text fits the width. */
function fit(ctx: CanvasRenderingContext2D, text: string, weight: number, start: number, maxWidth: number): number {
  let size = start
  ctx.font = `${weight} ${size}px ${FONT}`
  while (ctx.measureText(text).width > maxWidth && size > 20) {
    size -= 2
    ctx.font = `${weight} ${size}px ${FONT}`
  }
  return size
}

/**
 * The last picture of a large share: "See the full collection" with the store name and the short store link, so a
 * viewer who reaches the end knows where to find the rest. A link inside a picture cannot be tapped, so the tappable
 * link stays in the first picture's caption.
 */
export async function renderClosingCard(storeName: string, storeSlug?: string | null): Promise<Blob> {
  const canvas = document.createElement('canvas')
  canvas.width = SIZE
  canvas.height = SIZE
  const ctx = canvas.getContext('2d')
  if (!ctx) throw new Error('Canvas is not available')

  ctx.fillStyle = '#FAFAFA'
  ctx.fillRect(0, 0, SIZE, SIZE)
  ctx.lineWidth = 14
  ctx.strokeStyle = '#0A0A0A'
  ctx.strokeRect(40, 40, SIZE - 80, SIZE - 80)

  const maxWidth = SIZE - 220
  ctx.textAlign = 'center'
  ctx.textBaseline = 'alphabetic'

  ctx.fillStyle = '#0A0A0A'
  const headline = 'See the full collection'
  fit(ctx, headline, 800, 96, maxWidth)
  ctx.fillText(headline, SIZE / 2, 380)

  ctx.fillStyle = '#444748'
  const sub = `Order from ${storeName}`
  fit(ctx, sub, 600, 50, maxWidth)
  ctx.fillText(sub, SIZE / 2, 470)

  const link = shortStoreLink(storeSlug)
  const linkSize = fit(ctx, link, 800, 58, maxWidth - 100)
  const linkWidth = ctx.measureText(link).width
  const pillW = linkWidth + 100
  const pillH = linkSize * 2
  const pillX = (SIZE - pillW) / 2
  const pillY = 560
  ctx.fillStyle = '#DCFCE7'
  ctx.strokeStyle = '#15803D'
  ctx.lineWidth = 6
  ctx.beginPath()
  ctx.roundRect(pillX, pillY, pillW, pillH, pillH / 2)
  ctx.fill()
  ctx.stroke()
  ctx.fillStyle = '#15803D'
  ctx.fillText(link, SIZE / 2, pillY + pillH / 2 + linkSize * 0.35)

  ctx.textAlign = 'left'
  drawWatermark(ctx, SIZE, SIZE - 20, storeSlug)

  return new Promise((resolve, reject) => {
    canvas.toBlob(
      (b) => (b ? resolve(b) : reject(new Error('Could not export image'))),
      'image/jpeg',
      0.9,
    )
  })
}
