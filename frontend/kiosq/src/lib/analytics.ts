import { inject } from '@vercel/analytics'

const UUID = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/gi

/**
 * Starts Vercel Web Analytics: cookieless page counts, served from our own origin (/_vercel/insights), so the CSP is
 * unchanged. Before anything is sent, the URL is stripped of its query string and fragment (an order receipt token
 * can sit in the fragment) and pages that are private are not counted at all: order pages, admin and sign-in
 * callbacks. Seller app pages are counted with ids replaced by :id.
 */
export function startAnalytics(): void {
  inject({
    beforeSend: (event) => {
      let url: URL
      try {
        url = new URL(event.url)
      } catch {
        return null
      }
      const path = url.pathname
      if (path.startsWith('/orders') || path.startsWith('/admin') || path.startsWith('/auth')) return null
      url.search = ''
      url.hash = ''
      url.pathname = path.startsWith('/app') ? path.replace(UUID, ':id') : path
      return { ...event, url: url.toString() }
    },
  })
}
