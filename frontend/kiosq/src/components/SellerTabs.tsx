import { NavLink } from 'react-router'

const TABS = [
  { to: '/app', label: 'Home', end: true },
  { to: '/app/products', label: 'Products', end: false },
  { to: '/app/orders', label: 'Orders', end: false },
  { to: '/app/profile', label: 'Profile', end: false },
]

/** Bottom bar on phones, side menu from the md breakpoint up. */
export default function SellerTabs({ mobileBar = false }: { mobileBar?: boolean }) {
  return (
    <nav
      aria-label="Seller menu"
      className={
        mobileBar
          ? "fixed inset-x-0 bottom-0 z-40 grid grid-cols-4 border-t-2 border-ink bg-card pb-[env(safe-area-inset-bottom)]"
          : "flex w-56 shrink-0 flex-col gap-2 self-start"
      }
    >
      {TABS.map((tab) => (
        <NavLink
          key={tab.to}
          to={tab.to}
          end={tab.end}
          className={({ isActive }) =>
            `flex min-h-12 items-center font-bold ${
              mobileBar
                ? 'justify-center px-1 text-sm'
                : 'justify-start rounded-full border-2 border-ink px-5 text-base'
            } ${isActive ? 'bg-kiosq-green text-black' : mobileBar ? 'text-ink' : 'bg-card text-ink'}`
          }
        >
          {tab.label}
        </NavLink>
      ))}
    </nav>
  )
}
