import { NavLink } from 'react-router'

const TABS = [
  { to: '/app', label: 'Home', end: true },
  { to: '/app/products', label: 'Products', end: false },
  { to: '/app/orders', label: 'Orders', end: false },
  { to: '/app/profile', label: 'Profile', end: false },
]

export default function SellerTabs() {
  return (
    <nav
      aria-label="Seller menu"
      className="sticky bottom-0 grid grid-cols-4 border-t-2 border-ink bg-card"
    >
      {TABS.map((tab) => (
        <NavLink
          key={tab.to}
          to={tab.to}
          end={tab.end}
          className={({ isActive }) =>
            `flex min-h-12 items-center justify-center px-1 text-sm font-bold ${
              isActive ? 'bg-kiosq-green text-black' : 'text-ink'
            }`
          }
        >
          {tab.label}
        </NavLink>
      ))}
    </nav>
  )
}
