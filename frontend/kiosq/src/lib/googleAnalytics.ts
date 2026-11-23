import { GA_MEASUREMENT_ID, SITE_URL } from './config'
import { getConsent, removeConsent } from './consent'

declare global {
  interface Window {
    dataLayer?: unknown[]
    gtag?: (...args: unknown[]) => void
  }
}

/**
 * Pages where Google Analytics may run: the landing page, product and store pages, and the legal pages. Pages
 * with passwords, login tokens, order secrets, personal details or admin tools never get it.
 */
export function isTrackedPath(path: string): boolean {
  return (
    path === '/' ||
    path === '/terms' ||
    path === '/privacy' ||
    path.startsWith('/p/') ||
    path.startsWith('/s/')
  )
}

let loaded = false

function load(): void {
  if (loaded || !GA_MEASUREMENT_ID) return
  loaded = true
  window.dataLayer = window.dataLayer || []
  window.gtag = function gtag() {
    // gtag.js needs the arguments object itself, not an array.
    // eslint-disable-next-line prefer-rest-params
    window.dataLayer?.push(arguments)
  }
  window.gtag('js', new Date())
  // Page views are sent by hand below, with the path only. Ad personalisation and Google signals stay off.
  window.gtag('config', GA_MEASUREMENT_ID, {
    send_page_view: false,
    allow_google_signals: false,
    allow_ad_personalization_signals: false,
  })
  const script = document.createElement('script')
  script.async = true
  script.src = `https://www.googletagmanager.com/gtag/js?id=${encodeURIComponent(GA_MEASUREMENT_ID)}`
  document.head.appendChild(script)
}

function sendPageView(path: string): void {
  window.gtag?.('event', 'page_view', {
    page_path: path,
    page_location: `${SITE_URL}${path}`,
    page_title: document.title,
  })
}

function clearGoogleCookies(): void {
  const host = window.location.hostname
  const domains = ['', `; domain=${host}`, `; domain=.${host.replace(/^www\./, '')}`]
  document.cookie.split(';').forEach((cookie) => {
    const name = cookie.split('=')[0].trim()
    if (name === '_ga' || name.startsWith('_ga_') || name === '_gid') {
      domains.forEach((domain) => {
        document.cookie = `${name}=; Max-Age=0; path=/${domain}`
      })
    }
  })
}

/**
 * Called on every route change. Google Analytics loads only on a tracked page and only after the visitor accepted
 * cookies. The path is reported without the query string or fragment. If the visitor then moves to a page that must
 * stay free of third-party scripts, the page reloads, which drops the script.
 */
export function onRouteChange(path: string): void {
  if (!GA_MEASUREMENT_ID) return
  if (isTrackedPath(path)) {
    if (getConsent() === 'granted') {
      load()
      sendPageView(path)
    }
    return
  }
  if (loaded) window.location.reload()
}

/** Called right after the visitor taps Accept. */
export function onConsentGranted(path: string): void {
  if (!GA_MEASUREMENT_ID || !isTrackedPath(path)) return
  load()
  sendPageView(path)
}

/** "Cookie choices": forgets the answer, removes Google's cookies and reloads so the banner asks again. */
export function reopenCookieChoices(): void {
  removeConsent()
  clearGoogleCookies()
  window.location.reload()
}
