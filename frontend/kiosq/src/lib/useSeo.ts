import { useEffect } from 'react'
import { SITE_URL } from './config'

export type SeoOptions = {
  /** Page title. Keep it under about 60 characters. */
  title: string
  /** Search snippet. Keep it under about 155 characters. */
  description: string
  /** Path starting with /, for example /terms. Used for the canonical link and og:url. */
  path: string
  /** Absolute image URL. Defaults to the Kiosq share picture. */
  image?: string
  /** Keep the page out of search results. */
  noindex?: boolean
  /** Extra structured data (JSON-LD), added while the page is open. */
  jsonLd?: Record<string, unknown>
}

const DEFAULT_IMAGE = `${SITE_URL}/og-image.png`

function setMeta(attr: 'name' | 'property', key: string, content: string): () => void {
  let el = document.head.querySelector<HTMLMetaElement>(`meta[${attr}="${key}"]`)
  const created = !el
  const previous = el?.content ?? null
  if (!el) {
    el = document.createElement('meta')
    el.setAttribute(attr, key)
    document.head.appendChild(el)
  }
  el.content = content
  return () => {
    if (!el) return
    if (created) el.remove()
    else if (previous !== null) el.content = previous
  }
}

/**
 * Sets the title, description, canonical link, Open Graph and Twitter tags for the current page, and puts the old
 * values back when the page closes. Search engines that run scripts read these. Link previews from apps that do not
 * run scripts (WhatsApp) read the fixed tags in index.html instead.
 */
export function useSeo({ title, description, path, image, noindex, jsonLd }: SeoOptions): void {
  const jsonKey = jsonLd ? JSON.stringify(jsonLd) : ''
  useEffect(() => {
    const url = `${SITE_URL}${path}`
    const img = image ?? DEFAULT_IMAGE
    const previousTitle = document.title
    document.title = title

    const undo: Array<() => void> = [
      setMeta('name', 'description', description),
      setMeta('name', 'robots', noindex ? 'noindex, nofollow' : 'index, follow'),
      setMeta('property', 'og:title', title),
      setMeta('property', 'og:description', description),
      setMeta('property', 'og:url', url),
      setMeta('property', 'og:image', img),
      setMeta('name', 'twitter:title', title),
      setMeta('name', 'twitter:description', description),
      setMeta('name', 'twitter:image', img),
    ]

    let canonical = document.head.querySelector<HTMLLinkElement>('link[rel="canonical"]')
    const createdCanonical = !canonical
    const previousHref = canonical?.href ?? null
    if (!canonical) {
      canonical = document.createElement('link')
      canonical.rel = 'canonical'
      document.head.appendChild(canonical)
    }
    canonical.href = url

    let ld: HTMLScriptElement | null = null
    if (jsonKey) {
      ld = document.createElement('script')
      ld.type = 'application/ld+json'
      ld.textContent = jsonKey
      document.head.appendChild(ld)
    }

    return () => {
      document.title = previousTitle
      undo.forEach((fn) => fn())
      if (createdCanonical) canonical?.remove()
      else if (previousHref !== null && canonical) canonical.href = previousHref
      ld?.remove()
    }
  }, [title, description, path, image, noindex, jsonKey])
}

/** Naira text for structured data from integer kobo, with string math only. */
export function nairaForSchema(kobo: number): string {
  const whole = Math.trunc(kobo / 100)
  const rest = String(kobo % 100).padStart(2, '0')
  return `${whole}.${rest}`
}
