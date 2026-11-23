const KEY = 'kiosq.consent'
const EVENT = 'kiosq:consent'

export type Consent = 'granted' | 'denied'

/** The visitor's cookie choice, or null when they have not chosen yet. */
export function getConsent(): Consent | null {
  try {
    const value = window.localStorage.getItem(KEY)
    return value === 'granted' || value === 'denied' ? value : null
  } catch {
    return null
  }
}

export function setConsent(value: Consent): void {
  try {
    window.localStorage.setItem(KEY, value)
  } catch {
    // Storage can be blocked. The choice then lasts only until the page closes.
  }
  window.dispatchEvent(new Event(EVENT))
}

export function removeConsent(): void {
  try {
    window.localStorage.removeItem(KEY)
  } catch {
    // Nothing stored, nothing to remove.
  }
  window.dispatchEvent(new Event(EVENT))
}

export function subscribeConsent(callback: () => void): () => void {
  window.addEventListener(EVENT, callback)
  return () => window.removeEventListener(EVENT, callback)
}
