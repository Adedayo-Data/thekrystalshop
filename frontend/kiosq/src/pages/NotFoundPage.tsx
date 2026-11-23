import { Link } from 'react-router'
import { useSeo } from '../lib/useSeo'

export default function NotFoundPage() {
  useSeo({ title: 'Page not found | Kiosq', description: 'This page does not exist.', path: '/', noindex: true })
  return (
    <div className="p-4">
      <p>NotFoundPage</p>
      <Link to="/" className="font-bold underline">
        Go home
      </Link>
    </div>
  )
}
