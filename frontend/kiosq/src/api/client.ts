import type { ErrorCode, SellerAuthResponse } from '../types/api'
import { getApiBaseUrl } from '../lib/config'
import {
  clearSellerSession,
  getSellerToken,
  getSessionStatus,
  hasSessionHint,
  markSessionOffline,
  sellerTokenMsLeft,
  setSellerSession,
} from '../lib/session'
import tokenStore from '../lib/tokenStore'

export type AuthMode = 'none' | 'seller' | 'admin' | 'order'

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT'
  /** JSON-serialised when present. */
  body?: unknown
  /** Default 'none'. */
  auth?: AuthMode
  /** Required when auth === 'order'. */
  orderId?: string
  /** Extra headers, for example X-Step-Up-Token. Never put the seller or order token here. */
  headers?: Record<string, string>
  /** Send and accept cookies. Only the sign-in, refresh and sign-out calls need this. */
  cookies?: boolean
}

export class ApiError extends Error {
  status: number
  code: ErrorCode | 'NETWORK_ERROR'

  constructor(status: number, code: ApiError['code'], message: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
  }
}

type AuthFailureHandler = (kind: 'seller' | 'admin') => void

let authFailureHandler: AuthFailureHandler | null = null

export function setAuthFailureHandler(fn: AuthFailureHandler): void {
  authFailureHandler = fn
}

function fallbackCode(status: number): ErrorCode {
  if (status === 401) return 'UNAUTHORIZED'
  if (status === 403) return 'FORBIDDEN'
  if (status === 429) return 'RATE_LIMITED'
  return 'INTERNAL_ERROR'
}

function fallbackMessage(status: number): string {
  if (status === 401) return 'Not signed in'
  if (status === 403) return 'Not allowed'
  if (status === 429) return 'Too many requests'
  return 'Request failed'
}

async function readError(response: Response): Promise<ApiError> {
  const status = response.status
  try {
    const body: unknown = await response.json()
    if (body && typeof body === 'object') {
      const { code, message } = body as { code?: unknown; message?: unknown }
      if (typeof code === 'string' && typeof message === 'string' && code !== '') {
        return new ApiError(status, code as ErrorCode, message)
      }
    }
  } catch {
    // Not JSON. Fall through to the status fallback.
  }
  return new ApiError(status, fallbackCode(status), fallbackMessage(status))
}

/** One round trip. Adds the credential for `auth` and nothing else; retries and sign-in state live in `request`. */
async function send<T>(path: string, opts: RequestOptions): Promise<T> {
  const base = getApiBaseUrl()
  if (!base) {
    throw new Error('VITE_API_BASE_URL is not set. Add it to frontend/kiosq/.env (see .env.example).')
  }
  const auth = opts.auth ?? 'none'
  const headers: Record<string, string> = { Accept: 'application/json', ...opts.headers }

  if (auth === 'seller') {
    const token = getSellerToken()
    if (token) headers['Authorization'] = `Bearer ${token}`
  } else if (auth === 'admin') {
    const token = tokenStore.getAdmin()
    if (token) headers['Authorization'] = `Bearer ${token}`
  } else if (auth === 'order') {
    if (!opts.orderId) throw new Error("request: orderId is required when auth is 'order'")
    const token = tokenStore.getOrder(opts.orderId)
    if (token) headers['X-Order-Token'] = token
  }

  const init: RequestInit = { method: opts.method ?? 'GET', headers }
  if (opts.cookies) init.credentials = 'include'
  if (opts.body !== undefined) {
    headers['Content-Type'] = 'application/json'
    init.body = JSON.stringify(opts.body)
  }

  let response: Response
  try {
    response = await fetch(`${base}/api/v1${path}`, init)
  } catch {
    throw new ApiError(0, 'NETWORK_ERROR', 'Network request failed')
  }

  if (!response.ok) throw await readError(response)

  if (response.status === 204) return undefined as T
  try {
    return (await response.json()) as T
  } catch {
    throw new ApiError(response.status, 'INTERNAL_ERROR', 'Unreadable response')
  }
}

// ---------- Seller session ----------

export type RefreshResult = 'ok' | 'rejected' | 'unavailable'

let refreshing: Promise<RefreshResult> | null = null

async function refreshOnce(): Promise<RefreshResult> {
  try {
    const res = await send<SellerAuthResponse>('/auth/refresh', { method: 'POST', cookies: true })
    setSellerSession(res.token, res.expiresAt)
    return 'ok'
  } catch (err) {
    // 401: no valid cookie. 403: wrong origin. Either way this browser is not signed in.
    if (err instanceof ApiError && (err.status === 401 || err.status === 403)) return 'rejected'
    return 'unavailable'
  }
}

/**
 * Asks the server for a new access token using the refresh cookie. Calls from the same tab share one request, and
 * `navigator.locks` makes tabs take turns. The cookie is shared by all tabs and is replaced on every use, so a tab
 * that waits its turn simply uses the newer cookie.
 */
export function refreshSellerSession(): Promise<RefreshResult> {
  if (!refreshing) {
    const run = () => refreshOnce()
    const locked = typeof navigator !== 'undefined' && navigator.locks
      ? navigator.locks.request('kiosq-refresh', run)
      : run()
    refreshing = locked.then(
      (result) => {
        refreshing = null
        return result
      },
      () => {
        refreshing = null
        return 'unavailable' as const
      },
    )
  }
  return refreshing
}

/**
 * Called when a page that needs the seller loads. If this browser has signed in before, trade the refresh cookie for
 * an access token. A browser that never signed in makes no request.
 */
export async function ensureSellerSession(): Promise<void> {
  if (getSessionStatus() !== 'unknown') return
  if (!hasSessionHint()) {
    clearSellerSession()
    return
  }
  const result = await refreshSellerSession()
  if (result === 'rejected') clearSellerSession()
  else if (result === 'unavailable') markSessionOffline()
}

export async function request<T>(path: string, opts: RequestOptions = {}): Promise<T> {
  const auth = opts.auth ?? 'none'
  if (auth !== 'seller') {
    try {
      return await send<T>(path, opts)
    } catch (err) {
      if (err instanceof ApiError && err.status === 401 && auth === 'admin') {
        tokenStore.clearAdmin()
        authFailureHandler?.('admin')
      }
      throw err
    }
  }

  // Seller calls: have a session, renew it a little early, and renew-and-retry once if the server says 401.
  await ensureSellerSession()
  if (getSessionStatus() === 'signedIn' && sellerTokenMsLeft() < 30_000) await refreshSellerSession()
  try {
    return await send<T>(path, opts)
  } catch (err) {
    if (!(err instanceof ApiError) || err.status !== 401) throw err
    const result = await refreshSellerSession()
    if (result === 'ok') return send<T>(path, opts)
    if (result === 'rejected') {
      clearSellerSession()
      authFailureHandler?.('seller')
    }
    throw err
  }
}
