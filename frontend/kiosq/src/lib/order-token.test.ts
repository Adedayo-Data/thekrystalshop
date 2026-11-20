// Feature: 03-mvp-web-frontend, Property 7: Token is read from fragment or query
// **Validates: Requirements 14.1, 25.2**
import { describe, expect, it } from 'vitest'
import fc from 'fast-check'
import { readTokenFromLocation } from './orderToken'

// tokenStore.ts reads localStorage at import time, so it is imported lazily
// after the globals are stubbed.
async function loadTokenStore() {
  const mod = await import('./tokenStore')
  return mod
}

class MemoryStorage implements Storage {
  private map = new Map<string, string>()
  get length() {
    return this.map.size
  }
  clear() {
    this.map.clear()
  }
  getItem(key: string) {
    return this.map.has(key) ? (this.map.get(key) as string) : null
  }
  key(i: number) {
    return Array.from(this.map.keys())[i] ?? null
  }
  removeItem(key: string) {
    this.map.delete(key)
  }
  setItem(key: string, value: string) {
    this.map.set(key, value)
  }
}

const token = fc.stringMatching(/^[A-Za-z0-9_-]{1,64}$/)

describe('Property 7: Token is read from fragment or query', () => {
  it('reads the fragment token when present, even if the query also has one', () => {
    fc.assert(
      fc.property(token, fc.option(token, { nil: undefined }), (frag, query) => {
        const search = query ? `?t=${query}` : ''
        expect(readTokenFromLocation(`#t=${frag}`, search)).toBe(frag)
      }),
      { numRuns: 100 },
    )
  })

  it('falls back to the query token when the fragment has none', () => {
    fc.assert(
      fc.property(token, fc.constantFrom('', '#', '#other=1'), (query, hash) => {
        expect(readTokenFromLocation(hash, `?t=${query}`)).toBe(query)
      }),
      { numRuns: 100 },
    )
  })

  it('returns null when neither holds a token', () => {
    fc.assert(
      fc.property(
        fc.constantFrom('', '#', '#x=1', '#t='),
        fc.constantFrom('', '?', '?x=1', '?t='),
        (hash, search) => {
          expect(readTokenFromLocation(hash, search)).toBeNull()
        },
      ),
      { numRuns: 100 },
    )
  })

  it('stores, reads and clears order tokens per order id', async () => {
    const { createTokenStore } = await stubbedModule()
    await fc.assert(
      fc.asyncProperty(token, token, token, async (a, b, t) => {
        const store = createTokenStore(new MemoryStorage(), new MemoryStorage())
        store.setOrder(a, t)
        expect(store.getOrder(a)).toBe(t)
        if (a !== b) expect(store.getOrder(b)).toBeNull()
        store.clearOrder(a)
        expect(store.getOrder(a)).toBeNull()
      }),
      { numRuns: 100 },
    )
  })

  it('keeps seller JWT in local storage and admin JWT in session storage', async () => {
    const { createTokenStore, SELLER_KEY, ADMIN_KEY } = await stubbedModule()
    const local = new MemoryStorage()
    const session = new MemoryStorage()
    const store = createTokenStore(local, session)
    store.setSeller('s')
    store.setAdmin('a')
    expect(local.getItem(SELLER_KEY)).toBe('s')
    expect(session.getItem(ADMIN_KEY)).toBe('a')
    expect(local.getItem(ADMIN_KEY)).toBeNull()
    expect(session.getItem(SELLER_KEY)).toBeNull()
    store.clearSeller()
    store.clearAdmin()
    expect(store.getSeller()).toBeNull()
    expect(store.getAdmin()).toBeNull()
  })
})

async function stubbedModule() {
  const g = globalThis as Record<string, unknown>
  const hadLocal = 'localStorage' in g
  const hadSession = 'sessionStorage' in g
  if (!hadLocal) g.localStorage = new MemoryStorage()
  if (!hadSession) g.sessionStorage = new MemoryStorage()
  try {
    return await loadTokenStore()
  } finally {
    if (!hadLocal) delete g.localStorage
    if (!hadSession) delete g.sessionStorage
  }
}
