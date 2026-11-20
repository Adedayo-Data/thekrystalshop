import { describe, it, expect } from 'vitest'
import fc from 'fast-check'
import { BETA_CAP_KOBO } from './config'
import { formatNaira, parseNairaToKobo } from './money'

describe('money round trip', () => {
  // Feature: 03-mvp-web-frontend, Property 2: Money round trip
  // **Validates: Requirements 2.7, 25.1**
  it('parseNairaToKobo(formatNaira(kobo)) returns the same kobo', () => {
    fc.assert(
      fc.property(fc.integer({ min: 0, max: BETA_CAP_KOBO }), (kobo) => {
        expect(parseNairaToKobo(formatNaira(kobo))).toEqual({ ok: true, kobo })
      }),
      { numRuns: 200 },
    )
  })
})
