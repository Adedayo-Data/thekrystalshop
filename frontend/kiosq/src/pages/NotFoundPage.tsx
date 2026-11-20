import { Link } from 'react-router'

export default function NotFoundPage() {
  return (
    <div className="p-4">
      <p>NotFoundPage</p>
      <Link to="/" className="font-bold underline">
        Go home
      </Link>
    </div>
  )
}
