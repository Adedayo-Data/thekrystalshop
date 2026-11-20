import { describe, expect, it } from 'vitest'
import fc from 'fast-check'
import { parseNairaToKobo } from './money'

// Feature: 03-mvp-web-frontend, Property 4: Invalid input is rejected
// **Validates: Requirements 2.4, 2.5, 25.1**

const digits = (min: number, max: number) =>
  fc.array(fc.constantFrom(...'0123456789'.split('')), { minLength: min, maxLength: max }).map((a) => a.join(''))

const spaces = fc.array(fc.constantFrom(' ', '\t', '\n'), { maxLength: 5 }).map((a) => a.join(''))

describe('parseNairaToKobo rejects invalid input', () => {
  it('rejects text with more than 2 decimal places', () => {
    fc.assert(
      fc.property(digits(1, 6), digits(3, 8), (whole, fraction) => {
        expect(parseNairaToKobo(`${whole}.${fraction}`).ok).toBe(false)
      }),
      { numRuns: 100 },
    )
  })

  it('rejects empty or whitespace-only text', () => {
    fc.assert(
      fc.property(spaces, (ws) => {
        expect(parseNairaToKobo(ws).ok).toBe(false)
      }),
      { numRuns: 100 },
    )
  })

  it('rejects negative amounts', () => {
    fc.assert(
      fc.property(spaces, digits(1, 6), (ws, whole) => {
        expect(parseNairaToKobo(`${ws}-${whole}`).ok).toBe(false)
      }),
      { numRuns: 100 },
    )
  })

  it('rejects text containing non-numeric characters', () => {
    const bad = fc.constantFrom(...'abcxyzABCXYZ!@#$%^&*()_+=/\\:;<>?e'.split(''))
    fc.assert(
      fc.property(digits(0, 5), bad, digits(0, 5), (before, ch, after) => {
        expect(parseNairaToKobo(`${before}${ch}${after}`).ok).toBe(false)
      }),
      { numRuns: 100 },
    )
  })

  it('example: empty text', () => {
    expect(parseNairaToKobo('').ok).toBe(false)
    expect(parseNairaToKobo('   ').ok).toBe(false)
  })

  it('example: negative text', () => {
    expect(parseNairaToKobo('-500').ok).toBe(false)
  })

  it('example: 3-decimal text', () => {
    expect(parseNairaToKobo('100.123').ok).toBe(false)
  })
})
