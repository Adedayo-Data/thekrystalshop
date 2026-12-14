import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

/**
 * The seller session: access token in memory, silent refresh from the cookie, one retry after a 401.
 * Modules are imported fresh for every test because they keep state and read storage when first loaded.
 */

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

type Call = { url: string; init: RequestInit }

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

function sellerBody(token: string) {
  const expiresAt = new Date(Date.now() + 15 * 60 * 1000).toISOString()
  return { token, expiresAt, profile: { id: 'seller-1', email: 'a@b.co' } }
}

let local: MemoryStorage
let calls: Call[]

async function load() {
  vi.resetModules()
  const session = await import('../lib/session')
  const client = await import('./client')
  return { session, client }
}

function stubFetch(handler: (call: Call) => Response | Promise<Response>) {
  calls = []
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    const call = { url, init }
    calls.push(call)
    return handler(call)
  })
}

beforeEach(() => {
  local = new MemoryStorage()
  vi.stubGlobal('localStorage', local)
  vi.stubGlobal('sessionStorage', new MemoryStorage())
  vi.stubEnv('VITE_API_BASE_URL', 'https://api.example.test')
})

afterEach(() => {
  vi.unstubAllGlobals()
  vi.unstubAllEnvs()
})

describe('seller session', () => {
  it('removes the old localStorage token when the app loads', async () => {
    local.setItem('kiosq.seller.jwt', 'old-token')
    await load()
    expect(local.getItem('kiosq.seller.jwt')).toBeNull()
  })

  it('makes no request for a browser that has never signed in', async () => {
    stubFetch(() => json(500, {}))
    const { session, client } = await load()
    await client.ensureSellerSession()
    expect(calls).toHaveLength(0)
    expect(session.getSessionStatus()).toBe('signedOut')
  })

  it('restores the session from the cookie when the browser has signed in before', async () => {
    local.setItem('kiosq.session', '1')
    stubFetch(() => json(200, sellerBody('fresh-token')))
    const { session, client } = await load()
    await client.ensureSellerSession()
    expect(calls).toHaveLength(1)
    expect(calls[0].url).toBe('https://api.example.test/api/v1/auth/refresh')
    expect(calls[0].init.credentials).toBe('include')
    expect(session.getSessionStatus()).toBe('signedIn')
    expect(session.getSellerToken()).toBe('fresh-token')
  })

  it('never writes the access token to storage', async () => {
    stubFetch(() => json(200, sellerBody('secret-access-token')))
    const { session } = await load()
    session.setSellerSession('secret-access-token', new Date(Date.now() + 60_000).toISOString())
    const stored = JSON.stringify([...Array(local.length).keys()].map((i) => local.getItem(local.key(i) as string)))
    expect(stored).not.toContain('secret-access-token')
    expect(local.getItem('kiosq.session')).toBe('1')
  })

  it('after a 401 it refreshes once and retries the request with the new token', async () => {
    stubFetch((call) => {
      if (call.url.endsWith('/auth/refresh')) return json(200, sellerBody('token-2'))
      const auth = (call.init.headers as Record<string, string>)['Authorization']
      return auth === 'Bearer token-2' ? json(200, { ok: true }) : json(401, { code: 'UNAUTHORIZED', message: 'x' })
    })
    const { session, client } = await load()
    session.setSellerSession('token-1', new Date(Date.now() + 15 * 60 * 1000).toISOString())
    const result = await client.request<{ ok: boolean }>('/seller/profile', { auth: 'seller' })
    expect(result).toEqual({ ok: true })
    expect(calls.map((c) => c.url.split('/api/v1')[1])).toEqual(['/seller/profile', '/auth/refresh', '/seller/profile'])
  })

  it('shares one refresh between requests that fail at the same time', async () => {
    stubFetch(async (call) => {
      if (call.url.endsWith('/auth/refresh')) {
        await new Promise((resolve) => setTimeout(resolve, 20))
        return json(200, sellerBody('token-2'))
      }
      const auth = (call.init.headers as Record<string, string>)['Authorization']
      return auth === 'Bearer token-2' ? json(200, { ok: true }) : json(401, { code: 'UNAUTHORIZED', message: 'x' })
    })
    const { session, client } = await load()
    session.setSellerSession('token-1', new Date(Date.now() + 15 * 60 * 1000).toISOString())
    await Promise.all([
      client.request('/seller/a', { auth: 'seller' }),
      client.request('/seller/b', { auth: 'seller' }),
      client.request('/seller/c', { auth: 'seller' }),
    ])
    expect(calls.filter((c) => c.url.endsWith('/auth/refresh'))).toHaveLength(1)
  })

  it('signs the seller out and calls the failure handler when the refresh is refused', async () => {
    stubFetch((call) =>
      call.url.endsWith('/auth/refresh')
        ? json(401, { code: 'UNAUTHORIZED', message: 'Please sign in again.' })
        : json(401, { code: 'UNAUTHORIZED', message: 'x' }),
    )
    const { session, client } = await load()
    const handler = vi.fn()
    client.setAuthFailureHandler(handler)
    session.setSellerSession('token-1', new Date(Date.now() + 15 * 60 * 1000).toISOString())
    await expect(client.request('/seller/profile', { auth: 'seller' })).rejects.toMatchObject({ status: 401 })
    expect(handler).toHaveBeenCalledWith('seller')
    expect(session.getSessionStatus()).toBe('signedOut')
    expect(session.getSellerToken()).toBeNull()
    expect(local.getItem('kiosq.session')).toBeNull()
  })

  it('stays signed in, but marks the session offline, when the server cannot be reached', async () => {
    local.setItem('kiosq.session', '1')
    stubFetch(() => {
      throw new TypeError('offline')
    })
    const { session, client } = await load()
    await client.ensureSellerSession()
    expect(session.getSessionStatus()).toBe('offline')
    expect(local.getItem('kiosq.session')).toBe('1')
  })

  it('renews a token that is about to run out before sending the request', async () => {
    stubFetch((call) =>
      call.url.endsWith('/auth/refresh') ? json(200, sellerBody('token-2')) : json(200, { ok: true }),
    )
    const { session, client } = await load()
    session.setSellerSession('token-1', new Date(Date.now() + 5_000).toISOString())
    await client.request('/seller/profile', { auth: 'seller' })
    expect(calls.map((c) => c.url.split('/api/v1')[1])).toEqual(['/auth/refresh', '/seller/profile'])
    const sent = calls[1].init.headers as Record<string, string>
    expect(sent['Authorization']).toBe('Bearer token-2')
  })

  it('sends cookies only on calls that ask for them', async () => {
    stubFetch(() => json(200, {}))
    const { client } = await load()
    await client.request('/products/abc')
    await client.request('/auth/logout', { method: 'POST', cookies: true })
    expect(calls[0].init.credentials).toBeUndefined()
    expect(calls[1].init.credentials).toBe('include')
  })
})
