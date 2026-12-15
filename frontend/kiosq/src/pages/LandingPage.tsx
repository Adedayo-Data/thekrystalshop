import { Link } from "react-router";
import CookieChoicesButton from "../components/CookieChoicesButton";
import Icon from "../components/Icon";
import Logo from "../components/Logo";
import { SUPPORT_EMAIL, WATERMARK_LABEL, WHATSAPP_COMMUNITY_URL } from "../lib/config";
import { hasSessionHint } from "../lib/session";

// Drop a photo named hero.jpg, hero.png or hero.webp into src/assets/landing/ and it shows in the hero box.
// Without one, the box shows a placeholder icon.
const heroFiles = import.meta.glob("../assets/landing/hero.{jpg,jpeg,png,webp}", {
  eager: true,
  query: "?url",
  import: "default",
}) as Record<string, string>;
const HERO_IMAGE: string | undefined = Object.values(heroFiles)[0];

const STEPS = [
  {
    title: "Share your product link",
    body: `Add your item with a photo and price. Kiosq stamps a "${WATERMARK_LABEL}" badge with your store link on your photos so buyers know your deal is safe.`,
  },
  {
    title: "Buyer pays upfront",
    body: "Send your Kiosq link instead of your account number. The buyer pays first and gets a secret 4-digit PIN. You get an email the moment their payment lands.",
  },
  {
    title: "Deliver, enter the PIN, get paid",
    body: "Hand over the item and collect the buyer's PIN to mark it delivered. The buyer has 24 hours to check the item. After that, we pay you out to your bank account.",
  },
];

const PERKS = [
  {
    icon: "check" as const,
    title: "The money is there before you ship",
    body: "Every order is paid before you send anything, so you stop guessing who is serious.",
  },
  {
    icon: "share" as const,
    title: "Share in one tap",
    body: "Send one product, or pick up to 4 and share a collage with a link to your Kiosq page.",
  },
  {
    icon: "shield" as const,
    title: "Your price stays yours",
    body: "Buyers only see your asking price. Your own notes and settings are never shown to them.",
  },
  {
    icon: "lock" as const,
    title: "We handle disputes with you",
    body: `If a buyer reports a problem, we see it right away and sort it out. Questions? ${SUPPORT_EMAIL}`,
  },
];

const LINK_BASE =
  "inline-flex min-h-12 items-center justify-center gap-2 rounded-full border-2 px-6 py-2 text-base font-bold";

export default function LandingPage() {
  const signedIn = hasSessionHint();
  return (
    <div className="min-h-dvh bg-paper">
      <header className="mx-auto flex w-full max-w-6xl items-center justify-between px-4 py-3 md:px-8 md:py-5">
        <Logo size="md" />
        <nav className="flex items-center gap-2">
          {signedIn ? (
            <Link
              to="/app"
              className="inline-flex min-h-11 items-center rounded-full border-2 border-ink bg-ink px-5 text-sm font-bold text-white"
            >
              Open your dashboard
            </Link>
          ) : (
            <>
              <Link
                to="/login"
                className="inline-flex min-h-11 items-center rounded-full px-4 text-sm font-bold text-ink"
              >
                Log in
              </Link>
              <Link
                to="/signup"
                className="inline-flex min-h-11 items-center rounded-full border-2 border-ink bg-ink px-5 text-sm font-bold text-white"
              >
                Sign up free
              </Link>
            </>
          )}
        </nav>
      </header>

      <main className="mx-auto flex w-full max-w-6xl flex-col gap-14 px-4 pb-14 pt-4 md:gap-24 md:px-8 md:pt-10">
        <section className="grid items-center gap-10 md:grid-cols-2 md:gap-14">
          <div className="flex flex-col items-start gap-5">
            <p className="inline-flex items-center gap-2 rounded-full border-2 border-trust bg-trust-wash px-4 py-2 text-sm font-bold text-trust">
              <Icon name="shield" />
              Transactions protected by Kiosq
            </p>
            <h1 className="text-4xl font-extrabold leading-[1.1] tracking-tight md:text-6xl">
              Stop losing buyers who are scared to pay first.
            </h1>
            <p className="max-w-xl text-base text-ink-soft md:text-lg">
              Share one Kiosq link on WhatsApp, Instagram, or TikTok. Buyers pay upfront into
              escrow, so you ship knowing the money is already there. You get paid once the buyer
              confirms the item is genuine, or automatically after 24 hours if they say nothing.
              Free to set up and share. You keep 100% of your sale price—buyers are protected by escrow
              until delivery.
            </p>
            <div className="flex w-full flex-col gap-3 sm:w-auto sm:flex-row">
              {signedIn ? (
                <Link to="/app" className={`${LINK_BASE} border-ink bg-ink text-white hard-offset`}>
                  Go to your dashboard
                  <Icon name="chevron" />
                </Link>
              ) : (
                <>
                  <Link
                    to="/signup"
                    className={`${LINK_BASE} border-ink bg-ink text-white hard-offset`}
                  >
                    Create your free shop
                    <Icon name="chevron" />
                  </Link>
                  <Link to="/login" className={`${LINK_BASE} border-ink bg-card text-ink`}>
                    Log in
                  </Link>
                </>
              )}
            </div>
            <p className="text-sm text-hint">Sign up takes about a minute. No bank details needed to start.</p>
          </div>

          <div aria-hidden="true" className="dot-grid rounded-card border-2 border-ink bg-card p-5 md:p-8">
            <div className="mx-auto flex max-w-sm flex-col gap-4">
              <div className="relative flex aspect-[4/3] items-center justify-center rounded-card border-2 border-ink bg-paper">
                {HERO_IMAGE ? (
                  <img
                    src={HERO_IMAGE}
                    alt=""
                    width={800}
                    height={600}
                    fetchPriority="high"
                    className="size-full rounded-[10px] object-cover"
                  />
                ) : (
                  <Icon name="image" className="size-10 text-hint" />
                )}
                <span className="absolute bottom-3 right-3 inline-flex items-center gap-1.5 rounded-full border-2 border-ink bg-kiosq-green px-3 py-1 text-xs font-extrabold text-black">
                  <Icon name="shield" className="size-4" />
                  {WATERMARK_LABEL}
                </span>
              </div>
              <div className="flex items-center gap-3 rounded-card border-2 border-trust bg-trust-wash p-3 text-trust">
                <Icon name="check" className="shrink-0" />
                <div>
                  <p className="text-sm font-extrabold">Paid order ready to ship</p>
                  <p className="text-xs">The buyer has paid. The money is held in escrow.</p>
                </div>
              </div>
              <div className="flex items-center justify-between rounded-card border-2 border-ink bg-paper p-3">
                <span className="text-sm font-bold">Buyer's delivery PIN</span>
                <span className="font-mono text-lg font-extrabold tracking-[0.3em]">••••</span>
              </div>
            </div>
          </div>
        </section>

        <section aria-labelledby="how-it-works" className="flex flex-col gap-6">
          <h2 id="how-it-works" className="text-2xl font-extrabold tracking-tight md:text-4xl">
            How Kiosq works for you
          </h2>
          <ol className="grid gap-4 md:grid-cols-3">
            {STEPS.map((step, i) => (
              <li key={step.title} className="flex gap-4 rounded-card border-2 border-ink bg-card p-5 md:flex-col">
                <span
                  aria-hidden="true"
                  className="flex size-10 shrink-0 items-center justify-center rounded-full bg-ink text-lg font-extrabold text-white"
                >
                  {i + 1}
                </span>
                <div className="flex flex-col gap-1">
                  <h3 className="text-lg font-extrabold">{step.title}</h3>
                  <p className="text-sm text-ink-soft md:text-base">{step.body}</p>
                </div>
              </li>
            ))}
          </ol>
          <div className="flex items-start gap-3 rounded-card border-2 border-trust bg-trust-wash p-4 md:items-center md:p-5">
            <Icon name="check" className="mt-0.5 shrink-0 text-trust md:mt-0" />
            <p className="font-bold text-trust">
              Buyers pay before you ship. No chasing payment on delivery, and no getting ghosted
              after you share your account number.
            </p>
          </div>
        </section>

        <section aria-labelledby="built-for-sellers" className="flex flex-col gap-6">
          <h2 id="built-for-sellers" className="text-2xl font-extrabold tracking-tight md:text-4xl">
            Built for sellers like you
          </h2>
          <ul className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            {PERKS.map((perk) => (
              <li key={perk.title} className="flex flex-col gap-2 rounded-card border-2 border-ink bg-card p-5">
                <span className="flex size-10 items-center justify-center rounded-full border-2 border-ink bg-kiosq-green text-black">
                  <Icon name={perk.icon} />
                </span>
                <h3 className="text-base font-extrabold">{perk.title}</h3>
                <p className="text-sm text-ink-soft">{perk.body}</p>
              </li>
            ))}
          </ul>
        </section>

        <section className="flex flex-col items-start gap-5 rounded-card bg-ink p-6 text-white md:flex-row md:items-center md:justify-between md:p-10">
          <div className="flex flex-col gap-2">
            <h2 className="text-2xl font-extrabold md:text-4xl">Ready to sell with confidence?</h2>
            <p className="text-sm text-white/80 md:text-base">
              Create your shop, add your first product, and share the link today.
            </p>
          </div>
          <Link
            to="/signup"
            className={`${LINK_BASE} w-full border-white bg-white text-ink md:w-auto`}
          >
            Create your free shop
            <Icon name="chevron" />
          </Link>
        </section>
        <section
          aria-labelledby="community"
          className="flex flex-col items-start gap-4 rounded-card border-2 border-ink bg-card p-6 md:flex-row md:items-center md:justify-between md:p-8"
        >
          <h2 id="community" className="text-xl font-extrabold text-ink md:text-2xl">
            Join our WhatsApp community
          </h2>
          <a
            href={WHATSAPP_COMMUNITY_URL}
            target="_blank"
            rel="noopener noreferrer"
            className={`${LINK_BASE} w-full border-ink bg-kiosq-green text-black md:w-auto`}
          >
            <Icon name="whatsapp" />
            Join on WhatsApp
          </a>
        </section>
      </main>

      <footer className="border-t-2 border-ink px-4 py-6 text-center text-sm text-ink-soft">
        <p>
          Need help? Write to{" "}
          <a className="font-bold text-ink underline" href={`mailto:${SUPPORT_EMAIL}`}>
            {SUPPORT_EMAIL}
          </a>
        </p>
        <p className="mt-2 flex justify-center gap-4 font-bold">
          <Link to="/contact" className="underline">
            Message us
          </Link>
          <Link to="/terms" className="underline">
            Terms of Service
          </Link>
          <Link to="/privacy" className="underline">
            Privacy Policy
          </Link>
          <CookieChoicesButton label="Cookies" />
        </p>
      </footer>
    </div>
  );
}
