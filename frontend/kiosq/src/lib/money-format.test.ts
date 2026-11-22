import { describe, expect, it } from 'vitest'
import fc from 'fast-check'
import { formatNaira } from './money'

describe('formatNaira', () => {
  // Feature: 03-mvp-web-frontend, Property 1: Format shape
  // **Validates: Requirements 2.1, 2.2, 25.1**
  it('has the naira sign, 3-digit groups and kobo digits only when the remainder is not 0', () => {
    fc.assert(
      fc.property(fc.integer({ min: 0, max: Number.MAX_SAFE_INTEGER }), (kobo) => {
        const out = formatNaira(kobo)
        expect(out).toMatch(/^₦\d{1,3}(,\d{3})*(\.\d{2})?$/)

        const [whole, fraction] = out.slice(1).split('.')
        expect(whole.replace(/,/g, '')).toBe(String(Math.floor(kobo / 100)))
        if (kobo % 100 === 0) {
          expect(fraction).toBeUndefined()
        } else {
          expect(fraction).toBe(String(kobo % 100).padStart(2, '0'))
        }
      }),
      { numRuns: 200 },
    )
  })

  it('formats known examples', () => {
    expect(formatNaira(0)).toBe('₦0')
    expect(formatNaira(2_800_000)).toBe('₦28,000')
    expect(formatNaira(768_800)).toBe('₦7,688')
    expect(formatNaira(18_800)).toBe('₦188')
    expect(formatNaira(2_800_050)).toBe('₦28,000.50')
    expect(formatNaira(5)).toBe('₦0.05')
  })
})
