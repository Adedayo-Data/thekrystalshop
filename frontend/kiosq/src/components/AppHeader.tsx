import type { ReactNode } from 'react'
import Logo from './Logo'

type AppHeaderProps = {
  storeName?: string
  /** Right-side content, for example a logout button. */
  action?: ReactNode
}

export default function AppHeader({ storeName, action }: AppHeaderProps) {
  return (
    <header className="flex items-center justify-between gap-3 border-b-2 border-ink bg-paper px-4 py-2">
      <div className="flex min-w-0 items-center gap-3">
        <Logo size="md" />
        {storeName ? (
          <span className="truncate text-base font-bold text-ink">{storeName}</span>
        ) : null}
      </div>
      {action}
    </header>
  )
}
