import { Link, useParams } from 'react-router'
import ComingSoon from '../components/ComingSoon'

export default function OfferComingSoonPage() {
  const { productId } = useParams()
  return (
    <div className="mx-auto flex min-h-screen w-full max-w-[390px] flex-col gap-4 p-4">
      <meta name="robots" content="noindex" />
      <Link
        to={`/p/${productId ?? ''}`}
        className="inline-flex min-h-11 items-center text-sm font-bold text-ink underline"
      >
        Back to product
      </Link>
      <h1 className="text-xl font-bold text-ink">Price chat</h1>
      <p className="text-sm text-ink-soft">
        Soon you will be able to talk price with the seller here. It is not available yet.
      </p>
      <ComingSoon sample className="flex-1">
        <div className="flex flex-col gap-3">
          <div className="max-w-[80%] self-start rounded-card border-2 border-ink bg-card p-3 text-sm text-ink">
            Sample message: Hello, what is your best price?
          </div>
          <div className="max-w-[80%] self-end rounded-card border-2 border-ink bg-card p-3 text-sm text-ink">
            Sample message: I can offer a small discount.
          </div>
        </div>
      </ComingSoon>
      <ComingSoon>
        <form onSubmit={(e) => e.preventDefault()} className="flex gap-2">
          <input
            disabled
            aria-label="Type your offer"
            placeholder="Type your offer"
            className="min-h-12 flex-1 rounded-full border-2 border-ink bg-card px-4"
          />
          <button
            type="button"
            disabled
            className="min-h-12 rounded-full border-2 border-ink bg-ink px-5 font-bold text-white"
          >
            Send
          </button>
        </form>
      </ComingSoon>
    </div>
  )
}
