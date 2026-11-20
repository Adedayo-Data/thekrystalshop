import { describe, it, expect } from 'vitest'
import fc from 'fast-check'
import { buildReceiptLink, readTokenFromLocation } from './orderToken'

const ORIGIN = 'https://usekiosq.shop'
const tokenArb = fc.oneof(
  fc.string({ minLength: 1, maxLength: 64 }),
  fc
    .array(fc.constantFrom('#', '?', '&', '=', '+', '%', ' ', 'a', 'Z', '0', '-', '_', '/', 't'), {
      minLength: 1,
      maxLength: 40,
    })
    .map((chars) => chars.join('')),
)

describe('receipt link', () => {
  // Feature: 03-mvp-web-frontend, Property 6: Receipt link round trip and fragment only
  // **Validates: Requirements 14.2, 14.3, 25.2**
  it('round-trips the token and carries it only in the fragment', () => {
    fc.assert(
      fc.property(fc.uuid(), tokenArb, (orderId, token) => {
        const link = buildReceiptLink(ORIGIN, orderId, token)
        const url = new URL(link)
        expect(link).not.toContain('?')
        expect(url.search).toBe('')
        expect(url.hash.startsWith('#t=')).toBe(true)
        expect(readTokenFromLocation(url.hash, url.search)).toBe(token)
      }),
      { numRuns: 200 },
    )
  })
})
