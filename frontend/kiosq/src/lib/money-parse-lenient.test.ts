import { describe, expect, it } from 'vitest'
import fc from 'fast-check'
import { BETA_CAP_KOBO } from './config'
import { parseNairaToKobo } from './money'

// Feature: 03-mvp-web-frontend, Property 3: Parser ignores commas and spaces
// **Validates: Requirements 2.3, 25.1**

/** Independent expected kobo from digit strings, using BigInt only. */
function expectedKobo(whole: string, fraction: string): bigint {
  return BigInt(whole) * 100n + BigInt(fraction.padEnd(2, '0') || '0')
}

const wholeArb = fc.integer({ min: 0, max: Math.floor(BETA_CAP_KOBO / 100) + 1 }).map(String)
const fractionArb = fc.stringMatching(/^\d{0,2}$/)
const noiseArb = fc.array(
  fc.record({
    pos: fc.nat(1000),
    ch: fc.constantFrom(',', ' ', '\t', ',,', ' ,'),
  }),
  { maxLength: 12 },
)

function insertNoise(text: string, noise: { pos: number; ch: string }[]): string {
  let out = text
  for (const { pos, ch } of noise) {
    const at = pos % (out.length + 1)
    out = out.slice(0, at) + ch + out.slice(at)
  }
  return out
}

describe('Property 3: Parser ignores commas and spaces', () => {
  it('gives the clean-text result and the independent BigInt kobo value', () => {
    fc.assert(
      fc.property(wholeArb, fractionArb, fc.boolean(), noiseArb, (whole, fraction, hasDot, noise) => {
        const withDot = hasDot || fraction.length > 0
        const clean = withDot ? `${whole}.${fraction}` : whole
        const noisy = insertNoise(clean, noise)

        const noisyResult = parseNairaToKobo(noisy)
        expect(noisyResult).toEqual(parseNairaToKobo(clean))

        const expected = expectedKobo(whole, fraction)
        if (expected <= BigInt(BETA_CAP_KOBO)) {
          expect(noisyResult).toEqual({ ok: true, kobo: Number(expected) })
        } else {
          expect(noisyResult.ok).toBe(false)
        }
      }),
      { numRuns: 200 },
    )
  })

  it('parses a known example with commas and spaces', () => {
    expect(parseNairaToKobo(' 28, 000 .5 0')).toEqual({ ok: true, kobo: 2_800_050 })
  })
})
