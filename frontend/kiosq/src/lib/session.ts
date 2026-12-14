/**
 * The seller's sign-in state. The access token lives only in this module's memory, so a script cannot read it from
 * storage. It lasts 15 minutes; the HttpOnly refresh cookie (which JavaScript cannot see) gets a new one.
 *
 * The one thing kept in localStorage is a plain "this browser has a session" flag. It is not a credential. It only
 * tells the app whether to ask the server for a session when the page loads, so visitors who never signed in make no
 * extra request. The server decides everything.
 */
const HINT_KEY = 'kiosq.session'
const LEGACY_TOKEN_KEY = 'kiosq.seller.jwt'

/** `unknown`: not asked yet. `offline`: the server could not be reached, so the state is not known. */
export type SessionStatus = 'unknown' | 'signedIn' | 'signedOut' | 'offline'

let token: string | null = null
let expiresAtMs = 0
let status: SessionStatus = 'unknown'
const listeners = new Set<() => void>()

function storage(): Storage | null {
  try {
    return typeof localStorage === 'undefined' ? null : localStorage
  } catch {
    return null
  }
}

// The old build kept the whole token in localStorage. Remove it. Those sellers sign in once more.
try {
  storage()?.removeItem(LEGACY_TOKEN_KEY)
} catch {
  // Storage can be blocked. Nothing to clean up then.
}

function notify(): void {
  listeners.forEach((listener) => listener())
}

function setStatus(next: SessionStatus): void {
  if (status === next) return
  status = next
  notify()
}

function writeHint(on: boolean): void {
  try {
    if (on) storage()?.setItem(HINT_KEY, '1')
    else storage()?.removeItem(HINT_KEY)
  } catch {
    // Without the flag the app simply asks the server on every load.
  }
}

/** True when this browser has signed in before and not signed out. Safe to read synchronously. */
export function hasSessionHint(): boolean {
  try {
    return storage()?.getItem(HINT_KEY) === '1'
  } catch {
    return false
  }
}

export function getSellerToken(): string | null {
  return token
}

/** Milliseconds until the access token stops working. Zero when there is none. */
export function sellerTokenMsLeft(): number {
  return token ? Math.max(0, expiresAtMs - Date.now()) : 0
}

export function getSessionStatus(): SessionStatus {
  return status
}

export function subscribeSession(listener: () => void): () => void {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

/** Stores a fresh access token. `expiresAt` is the ISO time from the API; without it the token is treated as 15 minutes. */
export function setSellerSession(accessToken: string, expiresAt: string | null): void {
  token = accessToken
  const parsed = expiresAt ? Date.parse(expiresAt) : NaN
  expiresAtMs = Number.isNaN(parsed) ? Date.now() + 15 * 60 * 1000 : parsed
  writeHint(true)
  if (status === 'signedIn') notify()
  else setStatus('signedIn')
}

export function clearSellerSession(): void {
  token = null
  expiresAtMs = 0
  writeHint(false)
  setStatus('signedOut')
}

/** The server could not be reached, so we do not know. The flag stays so the next try can recover. */
export function markSessionOffline(): void {
  setStatus('offline')
}

/** Lets a retry start again from the beginning. */
export function resetSessionStatus(): void {
  setStatus('unknown')
}
