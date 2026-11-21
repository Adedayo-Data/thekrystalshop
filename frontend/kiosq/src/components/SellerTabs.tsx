import { NavLink } from 'react-router'

const TABS = [
  { to: '/app', label: 'Home', end: true },
  { to: '/app/products', label: 'Products', end: false },
  { to: '/app/orders', label: 'Orders', end: false },
  { to: '/app/profile', label: 'Profile', end: false },
]

/** Bottom bar on phones, side menu from the md breakpoint up. */
export default function SellerTabs() {
  return (
    <nav
      aria-label="Seller menu"
      className="sticky bottom-0 z-10 grid grid-cols-4 border-t-2 border-ink bg-card md:static md:flex md:w-56 md:shrink-0 md:flex-col md:gap-2 md:self-start md:border-t-0 md:bg-transparent md:p-0"
    >
      {TABS.map((tab) => (
        <NavLink
          key={tab.to}
          to={tab.to}
          end={tab.end}
          className={({ isActive }) =>
            `flex min-h-12 items-center justify-center px-1 text-sm font-bold md:justify-start md:rounded-full md:border-2 md:border-ink md:px-5 md:text-base ${
              isActive ? 'bg-kiosq-green text-black' : 'text-ink md:bg-card'
            }`
          }
        >
          {tab.label}
        </NavLink>
      ))}
    </nav>
  )
}
