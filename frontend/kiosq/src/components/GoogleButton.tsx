import { getApiBaseUrl } from '../lib/config'
import { getRef } from '../lib/ref'

/**
 * Starts Google sign-in by navigating to our API, which redirects to Google. No Google script is loaded in the
 * page, so the strict CSP stays as it is.
 */
export default function GoogleButton({ label = 'Continue with Google' }: { label?: string }) {
  const ref = getRef()
  const href = `${getApiBaseUrl() ?? ''}/api/v1/auth/google/start${ref ? `?ref=${encodeURIComponent(ref)}` : ''}`
  return (
    <a
      href={href}
      className="inline-flex min-h-12 w-full items-center justify-center gap-3 rounded-full border-2 border-ink bg-card px-6 py-2 text-base font-bold text-ink"
    >
      <svg width="20" height="20" viewBox="0 0 48 48" aria-hidden="true">
        <path fill="#EA4335" d="M24 9.5c3.5 0 6.6 1.2 9.1 3.6l6.8-6.8C35.8 2.4 30.3 0 24 0 14.6 0 6.5 5.4 2.6 13.2l7.9 6.1C12.4 13.6 17.7 9.5 24 9.5z" />
        <path fill="#4285F4" d="M46.5 24.5c0-1.6-.1-3.1-.4-4.5H24v9h12.7c-.6 3-2.3 5.5-4.8 7.2l7.6 5.9c4.4-4.1 7-10.1 7-17.6z" />
        <path fill="#FBBC05" d="M10.5 28.7c-.5-1.4-.8-3-.8-4.7s.3-3.2.8-4.7l-7.9-6.1C.9 16.4 0 20.1 0 24s.9 7.6 2.6 10.8l7.9-6.1z" />
        <path fill="#34A853" d="M24 48c6.5 0 11.9-2.1 15.9-5.8l-7.6-5.9c-2.1 1.4-4.9 2.3-8.3 2.3-6.3 0-11.6-4.1-13.5-9.8l-7.9 6.1C6.5 42.6 14.6 48 24 48z" />
      </svg>
      {label}
    </a>
  )
}
