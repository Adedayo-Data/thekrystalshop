import { reopenCookieChoices } from '../lib/googleAnalytics'

/** A small link that lets a visitor change their cookie answer. */
export default function CookieChoicesButton() {
  return (
    <button type="button" onClick={reopenCookieChoices} className="font-bold underline">
      Cookie choices
    </button>
  )
}
