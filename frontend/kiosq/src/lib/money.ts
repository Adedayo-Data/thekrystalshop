import { BETA_CAP_KOBO } from './config'

export type ParseResult = { ok: true; kobo: number } | { ok: false; error: string }

/** Formats integer kobo as naira text, e.g. ₦28,000 or ₦28,000.50. String math only. */
export function formatNaira(kobo: number): string {
  if (!Number.isSafeInteger(kobo)) {
    throw new Error('formatNaira needs a safe integer amount in kobo')
  }
  const negative = kobo < 0
  const digits = String(Math.abs(kobo)).padStart(3, '0')
  const whole = digits.slice(0, -2).replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  const fraction = digits.slice(-2)
  const body = fraction === '00' ? whole : `${whole}.${fraction}`
  return `${negative ? '-' : ''}₦${body}`
}

function capError(capKobo: number): ParseResult {
  return { ok: false, error: `Price can be at most ${formatNaira(capKobo)} during the beta` }
}

/** Converts naira text typed by a person into integer kobo without floats. */
export function parseNairaToKobo(text: string, capKobo: number = BETA_CAP_KOBO): ParseResult {
  let s = text.replace(/[,\s]/g, '')
  if (s.startsWith('₦')) s = s.slice(1)
  if (s === '') return { ok: false, error: 'Enter a price' }
  if (s.startsWith('-')) return { ok: false, error: 'Price cannot be negative' }
  if (!/^\d*(\.\d*)?$/.test(s) || !/\d/.test(s)) {
    return { ok: false, error: 'Enter numbers only, for example 28000 or 28000.50' }
  }

  const [wholeRaw, fractionRaw = ''] = s.split('.')
  if (fractionRaw.length > 2) return { ok: false, error: 'Use at most 2 decimal places' }

  const whole = wholeRaw.replace(/^0+/, '')
  if (whole.length > 9) return capError(capKobo)

  const koboText = (whole + fractionRaw.padEnd(2, '0')).replace(/^0+/, '') || '0'
  const kobo = Number(koboText)
  if (kobo > capKobo) return capError(capKobo)
  return { ok: true, kobo }
}
