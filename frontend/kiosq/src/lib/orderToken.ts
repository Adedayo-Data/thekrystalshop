/** Receipt link. The token goes in the fragment so it is never sent to a server. */
export function buildReceiptLink(origin: string, orderId: string, token: string): string {
  return `${origin}/orders/${orderId}#t=${encodeURIComponent(token)}`
}

/** Reads `#t=` first, then `?t=`. Returns null when neither holds a token. */
export function readTokenFromLocation(hash: string, search: string): string | null {
  const fromHash = new URLSearchParams(hash.startsWith('#') ? hash.slice(1) : hash).get('t')
  if (fromHash) return fromHash
  const fromSearch = new URLSearchParams(search).get('t')
  return fromSearch || null
}
