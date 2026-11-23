const REF_KEY = 'kiosq.ref'
const VALID = /^[a-z0-9_-]{1,40}$/

function clean(raw: string | null): string | null {
  if (!raw) return null
  const value = raw.trim().toLowerCase()
  return VALID.test(value) ? value : null
}

/**
 * Remembers the ?ref= tag from the first link a visitor arrives with, for example an ambassador's code. The first tag
 * wins, so a later link does not replace it. It is a short label, not personal data, and is sent only to our API
 * when the visitor signs up.
 */
export function captureRef(): void {
  try {
    const fromUrl = clean(new URLSearchParams(window.location.search).get('ref'))
    if (fromUrl && !window.localStorage.getItem(REF_KEY)) {
      window.localStorage.setItem(REF_KEY, fromUrl)
    }
  } catch {
    // Storage can be blocked. Signing up still works without a tag.
  }
}

export function getRef(): string | null {
  try {
    return clean(window.localStorage.getItem(REF_KEY))
  } catch {
    return null
  }
}
