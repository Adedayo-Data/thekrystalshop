export const ADMIN_KEY = 'kiosq.admin.jwt' // sessionStorage
export const orderKey = (orderId: string) => `kiosq.order.${orderId}` // localStorage

/**
 * Admin and buyer-order tokens. The seller's session is not here: it lives in session.ts (access token in memory,
 * refresh token in an HttpOnly cookie).
 */
export interface TokenStore {
  getAdmin(): string | null
  setAdmin(token: string): void
  clearAdmin(): void
  getOrder(orderId: string): string | null
  setOrder(orderId: string, token: string): void
  clearOrder(orderId: string): void
}

export function createTokenStore(local: Storage, session: Storage): TokenStore {
  return {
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
