import type { ReactNode } from 'react'
import { Link } from 'react-router'
import CookieChoicesButton from './CookieChoicesButton'
import Logo from './Logo'
import { SUPPORT_EMAIL } from '../lib/config'

type LegalLayoutProps = {
  title: string
  updated: string
  children: ReactNode
}

/** Shared frame for the Terms and Privacy pages. */
export default function LegalLayout({ title, updated, children }: LegalLayoutProps) {
  return (
    <div className="min-h-dvh bg-paper">
      <header className="mx-auto flex w-full max-w-3xl items-center justify-between px-4 py-4 md:px-8">
        <Link to="/" aria-label="Kiosq home">
          <Logo size="md" />
        </Link>
        <nav className="flex gap-4 text-sm font-bold">
          <Link to="/terms" className="underline">
            Terms
          </Link>
          <Link to="/privacy" className="underline">
            Privacy
          </Link>
        </nav>
      </header>
      <main className="mx-auto flex w-full max-w-3xl flex-col gap-6 px-4 pb-16 pt-4 md:px-8">
        <div className="flex flex-col gap-1">
          <h1 className="text-3xl font-extrabold tracking-tight md:text-4xl">{title}</h1>
          <p className="text-sm text-hint">Last updated: {updated}</p>
        </div>
        <div className="flex flex-col gap-6 text-base leading-relaxed text-ink">{children}</div>
        <p className="border-t-2 border-ink pt-4 text-sm text-ink-soft">
          Questions? Write to{' '}
          <a className="font-bold text-ink underline" href={`mailto:${SUPPORT_EMAIL}`}>
            {SUPPORT_EMAIL}
          </a>
          {' · '}
          <CookieChoicesButton />
        </p>
      </main>
    </div>
  )
}

export function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className="flex flex-col gap-2">
      <h2 className="text-xl font-extrabold">{title}</h2>
      {children}
    </section>
  )
}

export function Bullets({ items }: { items: string[] }) {
  return (
    <ul className="list-disc space-y-1 pl-6">
      {items.map((item) => (
        <li key={item}>{item}</li>
      ))}
    </ul>
  )
}
