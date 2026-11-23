export const SELLER_KEY = 'kiosq.seller.jwt' // localStorage
export const ADMIN_KEY = 'kiosq.admin.jwt' // sessionStorage
export const orderKey = (orderId: string) => `kiosq.order.${orderId}` // localStorage

export interface TokenStore {
  getSeller(): string | null
  setSeller(token: string): void
  clearSeller(): void
  getAdmin(): string | null
  setAdmin(token: string): void
  clearAdmin(): void
  getOrder(orderId: string): string | null
  setOrder(orderId: string, token: string): void
  clearOrder(orderId: string): void
}

export function createTokenStore(local: Storage, session: Storage): TokenStore {
  return {
    getSeller: () => local.getItem(SELLER_KEY),
    setSeller: (token) => local.setItem(SELLER_KEY, token),
    clearSeller: () => local.removeItem(SELLER_KEY),
    getAdmin: () => session.getItem(ADMIN_KEY),
    setAdmin: (token) => session.setItem(ADMIN_KEY, token),
    clearAdmin: () => session.removeItem(ADMIN_KEY),
    getOrder: (orderId) => local.getItem(orderKey(orderId)),
    setOrder: (orderId, token) => local.setItem(orderKey(orderId), token),
    clearOrder: (orderId) => local.removeItem(orderKey(orderId)),
  }
}

export const tokenStore = createTokenStore(localStorage, sessionStorage)
export default tokenStore

/**
 * True when the JWT `exp` claim is within `withinSeconds` (default 1 hour) or
 * already past. Reads only `exp`. For an "expires soon" notice only; the
 * server decides authorization. Returns false when the token cannot be read.
 */
export function tokenExpiresSoon(jwt: string, withinSeconds = 3600): boolean {
  try {
    const part = jwt.split('.')[1]
    if (!part) return false
    const b64 = part.replace(/-/g, '+').replace(/_/g, '/')
    const padded = b64 + '='.repeat((4 - (b64.length % 4)) % 4)
    const exp = (JSON.parse(atob(padded)) as { exp?: unknown }).exp
    if (typeof exp !== 'number') return false
    return exp * 1000 - Date.now() <= withinSeconds * 1000
  } catch {
    return false
  }
}

/**
 * True when a seller token is stored and its `exp` has not passed. Used only to route a signed-in seller past the
 * login and signup pages and to label landing page buttons. The server still decides access: a rejected token is
 * cleared on the first 401 and the seller lands on the login page.
 */
export function hasActiveSellerSession(): boolean {
  const token = tokenStore.getSeller()
  return token !== null && !tokenExpiresSoon(token, 0)
}
