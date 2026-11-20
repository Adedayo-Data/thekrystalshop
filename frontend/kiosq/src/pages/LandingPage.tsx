import { Link } from "react-router";
import Card from "../components/Card";
import ComingSoon from "../components/ComingSoon";
import Icon from "../components/Icon";
import Logo from "../components/Logo";

const STEPS = [
  {
    title: "Buyer pays into escrow",
    body: "The buyer opens your link and pays. The money is held, not sent to you yet.",
  },
  {
    title: "Seller sends the item",
    body: "You send the item. The buyer gives the delivery person a 4-digit PIN, and you type it in on delivery.",
  },
  {
    title: "Buyer confirms, money is released",
    body: "The buyer has 24 hours to check the item. Then the money is released to you.",
  },
];

const LINK_BASE =
  "inline-flex min-h-12 w-full items-center justify-center rounded-full border-2 px-6 py-2 text-base font-bold";

export default function LandingPage() {
  return (
    <main className="mx-auto flex w-full max-w-md flex-col gap-8 px-4 py-8">
      <header className="flex flex-col items-center gap-4 text-center">
        <Logo size="lg" />
        <h1 className="text-3xl font-extrabold leading-tight">
          Sell on WhatsApp and Instagram with trust
        </h1>
        <p className="text-base text-ink-soft">
          Share a product link. Your buyer pays into escrow, and you get paid
          when the deal is done.
        </p>
        <p className="inline-flex items-center gap-2 rounded-full border-2 border-trust bg-trust-wash px-4 py-2 text-sm font-bold text-trust">
          <Icon name="shield" />
          Pay safe with Kiosq
        </p>
      </header>

      <div className="flex flex-col gap-3">
        <Link
          to="/signup"
          className={`${LINK_BASE} border-ink bg-ink text-white hard-offset`}
        >
          Create your free shop
        </Link>
        <Link
          to="/login"
          className={`${LINK_BASE} border-ink bg-card text-ink`}
        >
          Log in
        </Link>
      </div>

      <section aria-labelledby="how-it-works" className="flex flex-col gap-3">
        <h2 id="how-it-works" className="text-xl font-extrabold">
          How it works
        </h2>
        <ol className="flex flex-col gap-3">
          {STEPS.map((step, i) => (
            <li key={step.title}>
              <Card className="flex gap-3">
                <span
                  aria-hidden="true"
                  className="flex size-8 shrink-0 items-center justify-center rounded-full border-2 border-ink font-bold"
                >
                  {i + 1}
                </span>
                <div>
                  <h3 className="font-bold">{step.title}</h3>
                  <p className="text-sm text-ink-soft">{step.body}</p>
                </div>
              </Card>
            </li>
          ))}
        </ol>
      </section>

      <Card className="flex items-start gap-3 border-trust bg-trust-wash">
        <Icon name="lock" className="mt-0.5 shrink-0 text-trust" />
        <p className="font-bold text-trust">
          Your money is held in escrow until you confirm delivery.
        </p>
      </Card>

      <section aria-labelledby="more-soon" className="flex flex-col gap-4">
        <h2 id="more-soon" className="text-xl font-extrabold">
          More on the way
        </h2>
        <ComingSoon>
          <Card>
            <h3 className="font-bold">Haggle with a price chat</h3>
            <p className="text-sm text-ink-soft">
              Let buyers make an offer on your products.
            </p>
          </Card>
        </ComingSoon>
        <ComingSoon>
          <Card>
            <h3 className="font-bold">Share your whole catalog</h3>
            <p className="text-sm text-ink-soft">
              One link to all your products.
            </p>
          </Card>
        </ComingSoon>
      </section>
    </main>
  );
}
