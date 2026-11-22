import { SITE_HOST, WATERMARK_LABEL } from './config'

const SHIELD = new Path2D('M12 2 4 5v6c0 5 3.4 9.4 8 11 4.6-1.6 8-6 8-11V5z')
const CHECK = new Path2D('m8.5 12 2.5 2.5 4.5-5')

/** The short link printed on the badge, for example usekiosq.shop/s/hydraglow-essentials. */
export function shortStoreLink(storeSlug?: string | null): string {
  return storeSlug ? `${SITE_HOST}/s/${storeSlug}` : SITE_HOST
}

/**
 * Draws the "Protected by Kiosq" badge in the bottom-right corner: a frosted white pill with a shield icon, the
 * label and the store's short link. High contrast, and sized from the image width so it reads in a WhatsApp preview.
 * Only the store link is printed. No price, floor price, PIN or token ever goes on an image.
 */
export function drawWatermark(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  storeSlug?: string | null,
): void {
  const link = shortStoreLink(storeSlug)
  const margin = Math.round(width * 0.03)
  let unit = Math.max(12, Math.round(width * 0.034))

  const measure = (u: number) => {
    ctx.font = `800 ${u}px "Plus Jakarta Sans", sans-serif`
    const labelW = ctx.measureText(WATERMARK_LABEL).width
    ctx.font = `600 ${Math.round(u * 0.78)}px "Plus Jakarta Sans", sans-serif`
    const linkW = ctx.measureText(link).width
    const icon = u * 1.9
    const padX = u * 0.85
    const gap = u * 0.6
    return { icon, padX, gap, textW: Math.max(labelW, linkW), pillW: padX * 2 + icon + gap + Math.max(labelW, linkW) }
  }

  let m = measure(unit)
  while (m.pillW > width - margin * 2 && unit > 8) {
    unit -= 1
    m = measure(unit)
  }
  const pillH = unit * 3.1
  const x = width - m.pillW - margin
  const y = height - pillH - margin

  ctx.save()
  ctx.shadowColor = 'rgba(0,0,0,0.35)'
  ctx.shadowBlur = unit * 0.8
  ctx.shadowOffsetY = unit * 0.15
  ctx.fillStyle = 'rgba(255,255,255,0.88)'
  ctx.beginPath()
  ctx.roundRect(x, y, m.pillW, pillH, pillH / 2)
  ctx.fill()
  ctx.restore()

  ctx.lineWidth = Math.max(1.5, unit * 0.12)
  ctx.strokeStyle = '#0A0A0A'
  ctx.beginPath()
  ctx.roundRect(x, y, m.pillW, pillH, pillH / 2)
  ctx.stroke()

  // Shield icon
  const iconX = x + m.padX
  const iconY = y + (pillH - m.icon) / 2
  ctx.save()
  ctx.translate(iconX, iconY)
  ctx.scale(m.icon / 24, m.icon / 24)
  ctx.fillStyle = '#15803D'
  ctx.fill(SHIELD)
  ctx.strokeStyle = '#FFFFFF'
  ctx.lineWidth = 2.4
  ctx.lineCap = 'round'
  ctx.lineJoin = 'round'
  ctx.stroke(CHECK)
  ctx.restore()

  // Text
  const textX = iconX + m.icon + m.gap
  ctx.textBaseline = 'alphabetic'
  ctx.fillStyle = '#0A0A0A'
  ctx.font = `800 ${unit}px "Plus Jakarta Sans", sans-serif`
  ctx.fillText(WATERMARK_LABEL, textX, y + pillH * 0.46)
  ctx.fillStyle = '#15803D'
  ctx.font = `600 ${Math.round(unit * 0.78)}px "Plus Jakarta Sans", sans-serif`
  ctx.fillText(link, textX, y + pillH * 0.78)
}
