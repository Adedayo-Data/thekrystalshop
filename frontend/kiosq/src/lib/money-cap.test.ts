import { describe, expect, it } from 'vitest'
import fc from 'fast-check'
import { BETA_CAP_KOBO } from './config'
import { formatNaira, parseNairaToKobo } from './money'
// Feature: 03-mvp-web-frontend, Property 5: Cap is enforced
// **Validates: Requirements 2.6, 25.1**
/** Naira text for a kobo amount given as a digit string, using string math only. */
function nairaText(koboDigits: string): string {
  const padded = koboDigits.padStart(3, '0')
  return `${padded.slice(0, -2)}.${padded.slice(-2)}`
}
const digitString = (min: number, max: number) =>
  fc.array(fc.constantFrom(...'0123456789'.split('')), { minLength: min, maxLength: max }).map((a) => a.join(''))
describe('parseNairaToKobo enforces the beta cap', () => {
  it('rejects every amount above the cap with an error naming the cap', () => {
    const overCap = fc.oneof(
      fc.integer({ min: BETA_CAP_KOBO + 1, max: Number.MAX_SAFE_INTEGER }).map(String),
      // many digits, leading digit non-zero so the value is far above the cap
      fc.tuple(fc.constantFrom(...'123456789'.split('')), digitString(8, 40)).map(([d, rest]) => d + rest),
    )
    fc.assert(
      fc.property(overCap, (kobo) => {
        const result = parseNairaToKobo(nairaText(kobo))
        expect(result.ok).toBe(false)
        if (!result.ok) expect(result.error).toContain(formatNaira(BETA_CAP_KOBO))
      }),
      { numRuns: 200 },
    )
  })
  it('accepts every amount up to and including the cap', () => {
    fc.assert(
      fc.property(fc.integer({ min: 1, max: BETA_CAP_KOBO }), (kobo) => {
        const result = parseNairaToKobo(nairaText(String(kobo)))
        expect(result).toEqual({ ok: true, kobo })
      }),
      { numRuns: 200 },
    )
  })
  it('handles the boundary examples', () => {
    expect(formatNaira(BETA_CAP_KOBO)).toBe('₦50,000')
    expect(parseNairaToKobo('50,000')).toEqual({ ok: true, kobo: BETA_CAP_KOBO })
    const over = parseNairaToKobo('50,000.01')
    expect(over.ok).toBe(false)
    if (!over.ok) expect(over.error).toContain('₦50,000')
  })
})
