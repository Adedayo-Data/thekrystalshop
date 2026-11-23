import { GTM_ID } from './config'

declare global {
  interface Window {
    dataLayer?: Record<string, unknown>[]
  }
}

/**
 * Pages where Google Tag Manager may run: the landing page, product and store pages, and the legal pages. Pages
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
  if (loaded || !GTM_ID) return
  loaded = true
  window.dataLayer = window.dataLayer || []
  window.dataLayer.push({ 'gtm.start': Date.now(), event: 'gtm.js' })
  const script = document.createElement('script')
  script.async = true
  script.src = `https://www.googletagmanager.com/gtm.js?id=${encodeURIComponent(GTM_ID)}`
  document.head.appendChild(script)
}

/**
 * Called on every route change. On a tracked page it loads Tag Manager once and reports the page path (never the
 * query string or fragment). If the visitor then moves to a page that must stay free of third-party scripts, the
 * page is reloaded, which drops the script, because a script that is already running cannot be unloaded.
 */
export function onRouteChange(path: string, isFirstPage: boolean): void {
  if (!GTM_ID) return
  if (isTrackedPath(path)) {
    load()
    if (!isFirstPage) {
      window.dataLayer = window.dataLayer || []
      window.dataLayer.push({ event: 'page_view', page_path: path })
    }
    return
  }
  if (loaded) window.location.reload()
}
