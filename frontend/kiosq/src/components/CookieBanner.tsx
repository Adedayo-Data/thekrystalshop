import { useSyncExternalStore } from 'react'
import { Link, useLocation } from 'react-router'
import { getConsent, setConsent, subscribeConsent } from '../lib/consent'
import { isTrackedPath, onConsentGranted } from '../lib/googleAnalytics'
import Button from './Button'

/** Asks about Google Analytics cookies on the public pages where it would run. Accept and Decline look equal in weight. */
export default function CookieBanner() {
  const { pathname } = useLocation()
  const consent = useSyncExternalStore(subscribeConsent, getConsent, () => null)
  if (consent !== null || !isTrackedPath(pathname)) return null

  return (
    <div
      role="dialog"
      aria-label="Cookie choices"
      className="fixed inset-x-0 bottom-0 z-50 border-t-2 border-ink bg-card p-4 pb-[max(1rem,env(safe-area-inset-bottom))]"
    >
      <div className="mx-auto flex max-w-3xl flex-col gap-3 md:flex-row md:items-center md:justify-between">
        <p className="text-sm text-ink">
          We use Google Analytics cookies on our public pages to count visits and see which pages help. We never use
          them on login, order or seller pages.{' '}
          <Link to="/privacy" className="font-bold underline">
            Read more
          </Link>
        </p>
        <div className="flex gap-2">
          <Button
            variant="secondary"
            onClick={() => setConsent('denied')}
          >
            Decline
          </Button>
          <Button
            variant="secondary"
            onClick={() => {
              setConsent('granted')
              onConsentGranted(pathname)
            }}
          >
            Accept
          </Button>
        </div>
      </div>
    </div>
  )
}
