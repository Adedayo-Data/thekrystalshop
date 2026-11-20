import { describe, expect, it } from 'vitest'
import fc from 'fast-check'
import { isCloudinaryUrl } from './cloudinary'
// Feature: 03-mvp-web-frontend, Property 8: Cloudinary URL check
// **Validates: Requirements 7.7, 25.3**

const chars = (set: string) => fc.constantFrom(...set.split(''))
const cloudName = fc
  .array(chars('abcdefghijklmnopqrstuvwxyz0123456789_-'), { minLength: 1, maxLength: 20 })
  .map((a) => a.join(''))
const segment = fc
  .array(chars('abcdefghijklmnopqrstuvwxyz0123456789_-'), { minLength: 1, maxLength: 12 })
  .map((a) => a.join(''))
const rest = fc
  .tuple(fc.array(segment, { minLength: 1, maxLength: 4 }), fc.constantFrom('jpg', 'png', 'webp'))
  .map(([segs, ext]) => `${segs.join('/')}.${ext}`)

const valid = fc.tuple(cloudName, rest).map(([cloud, tail]) => ({
  cloud,
  tail,
  url: `https://res.cloudinary.com/${cloud}/image/upload/${tail}`,
}))

const runs = { numRuns: 200 }

describe('isCloudinaryUrl', () => {
  it('accepts valid URLs for the matching cloud name', () => {
    fc.assert(
      fc.property(valid, ({ cloud, url }) => {
        expect(isCloudinaryUrl(url, cloud)).toBe(true)
      }),
      runs,
    )
  })

  it('rejects a different cloud name', () => {
    fc.assert(
      fc.property(valid, cloudName, ({ cloud, url }, other) => {
        fc.pre(other !== cloud)
        expect(isCloudinaryUrl(url, other)).toBe(false)
      }),
      runs,
    )
  })

  it('rejects a cloud name that is only a prefix (demo vs demo2), both ways', () => {
    fc.assert(
      fc.property(valid, chars('abcdefghijklmnopqrstuvwxyz0123456789_-'), ({ cloud, tail }, extra) => {
        const longer = cloud + extra
        expect(isCloudinaryUrl(`https://res.cloudinary.com/${longer}/image/upload/${tail}`, cloud)).toBe(false)
        expect(isCloudinaryUrl(`https://res.cloudinary.com/${cloud}/image/upload/${tail}`, longer)).toBe(false)
      }),
      runs,
    )
  })

  it('rejects http, other hosts, credentials and explicit ports', () => {
    fc.assert(
      fc.property(valid, ({ cloud, tail }) => {
        const path = `/${cloud}/image/upload/${tail}`
        const bad = [
          `http://res.cloudinary.com${path}`,
          `https://res.cloudinary.com.evil.example${path}`,
          `https://res.cloudinary.com@evil.example${path}`,
          `https://evil.example@res.cloudinary.com${path}`,
          `https://evil.example${path}`,
          `https://res.cloudinary.com:8443${path}`,
          `https://res.cloudinary.com:80${path}`,
        ]
        for (const url of bad) expect(isCloudinaryUrl(url, cloud)).toBe(false)
      }),
      runs,
    )
  })

  it('rejects wrong paths', () => {
    fc.assert(
      fc.property(valid, ({ cloud, tail }) => {
        const bad = [
          `https://res.cloudinary.com/${cloud}/video/upload/${tail}`,
          `https://res.cloudinary.com/${cloud}/raw/upload/${tail}`,
          `https://res.cloudinary.com/${cloud}/image/fetch/${tail}`,
          `https://res.cloudinary.com/x/${cloud}/image/upload/${tail}`,
          `https://res.cloudinary.com/${cloud}`,
        ]
        for (const url of bad) expect(isCloudinaryUrl(url, cloud)).toBe(false)
      }),
      runs,
    )
  })

  it('handles a real-shaped example and bad input', () => {
    const url = 'https://res.cloudinary.com/demo/image/upload/v1699999999/kiosq/abc123.jpg'
    expect(isCloudinaryUrl(url, 'demo')).toBe(true)
    expect(isCloudinaryUrl(url, 'demo2')).toBe(false)
    expect(isCloudinaryUrl(url, '')).toBe(false)
    expect(isCloudinaryUrl('not a url', 'demo')).toBe(false)
  })
})
