import type { ErrorCode } from '../types/api'
import { getApiBaseUrl } from '../lib/config'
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

export async function request<T>(path: string, opts: RequestOptions = {}): Promise<T> {
  const base = getApiBaseUrl()
  if (!base) {
    throw new Error('VITE_API_BASE_URL is not set. Add it to frontend/kiosq/.env (see .env.example).')
  }
  const auth = opts.auth ?? 'none'
  const headers: Record<string, string> = { Accept: 'application/json' }

  if (auth === 'seller' || auth === 'admin') {
    const token = auth === 'seller' ? tokenStore.getSeller() : tokenStore.getAdmin()
    if (token) headers['Authorization'] = `Bearer ${token}`
  } else if (auth === 'order') {
    if (!opts.orderId) throw new Error("request: orderId is required when auth is 'order'")
    const token = tokenStore.getOrder(opts.orderId)
    if (token) headers['X-Order-Token'] = token
  }

  const init: RequestInit = { method: opts.method ?? 'GET', headers }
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

  if (!response.ok) {
    const error = await readError(response)
    if (response.status === 401 && (auth === 'seller' || auth === 'admin')) {
      if (auth === 'seller') tokenStore.clearSeller()
      else tokenStore.clearAdmin()
      authFailureHandler?.(auth)
    }
    throw error
  }

  if (response.status === 204) return undefined as T
  try {
    return (await response.json()) as T
  } catch {
    throw new ApiError(response.status, 'INTERNAL_ERROR', 'Unreadable response')
  }
}
