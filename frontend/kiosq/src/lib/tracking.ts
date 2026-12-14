import { trackProductEvent } from '../api/products'
import { hasSessionHint } from './session'
import { tokenStore } from './tokenStore'

const VISITOR_KEY = 'kiosq.visitor'

/** A random id kept in this browser. It holds no personal data and is sent only to our API. */
function visitorId(): string {
  try {
    const existing = window.localStorage.getItem(VISITOR_KEY)
    if (existing && /^[A-Za-z0-9-]{16,64}$/.test(existing)) return existing
    const created = crypto.randomUUID()
    window.localStorage.setItem(VISITOR_KEY, created)
    return created
  } catch {
    return crypto.randomUUID()
  }
}

/**
 * Counts an anonymous page view or Buy tap for the admin. Skipped when a seller or admin is logged in on this
 * browser, so owners testing their own links do not inflate the numbers. Failures are ignored on purpose.
 */
export function trackEvent(productId: string, type: 'VIEW' | 'BUY_TAP'): void {
  if (hasSessionHint() || tokenStore.getAdmin()) return
  trackProductEvent(productId, { type, visitorId: visitorId() }).catch(() => undefined)
}
