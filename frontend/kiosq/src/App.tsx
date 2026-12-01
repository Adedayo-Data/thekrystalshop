import { Component, useEffect } from 'react'
import type { ErrorInfo, ReactNode } from 'react'
import { Route, Routes, useLocation, useNavigate } from 'react-router'
import { setAuthFailureHandler } from './api/client'
import CookieBanner from './components/CookieBanner'
import DevConfigError from './components/DevConfigError'
import RedirectIfSignedIn from './components/RedirectIfSignedIn'
import RequireAdmin from './components/RequireAdmin'
import RequireSeller from './components/RequireSeller'
import { getApiBaseUrl } from './lib/config'
import { onRouteChange } from './lib/googleAnalytics'
import { captureRef } from './lib/ref'
import AddProductsPage from './pages/AddProductsPage'
import AdminLoginPage from './pages/AdminLoginPage'
import AdminEmailPage from './pages/AdminEmailPage'
import AdminPage from './pages/AdminPage'
import ContactPage from './pages/ContactPage'
import EditProductPage from './pages/EditProductPage'
import GoogleCallbackPage from './pages/GoogleCallbackPage'
import LandingPage from './pages/LandingPage'
import LoginPage from './pages/LoginPage'
import NotFoundPage from './pages/NotFoundPage'
import OrderPage from './pages/OrderPage'
import PrivacyPage from './pages/PrivacyPage'
import ProductPage from './pages/ProductPage'
import ProductsPage from './pages/ProductsPage'
import ProfilePage from './pages/ProfilePage'
import SellerDashboardPage from './pages/SellerDashboardPage'
import SellerLayout from './pages/SellerLayout'
import SellerOrderPage from './pages/SellerOrderPage'
import SellerOrdersPage from './pages/SellerOrdersPage'
import SignupPage from './pages/SignupPage'
import TermsPage from './pages/TermsPage'
import StorefrontPage from './pages/StorefrontPage'

class ErrorBoundary extends Component<{ children: ReactNode }, { failed: boolean }> {
  state = { failed: false }

  static getDerivedStateFromError() {
    return { failed: true }
  }

  componentDidCatch(error: Error, _info: ErrorInfo) {
    void _info
    // Message only. Never log the stack, props or storage.
    console.error(error.message)
  }

  render() {
    if (this.state.failed) {
      return (
        <div role="alert" className="p-4 text-base text-ink">
          Something broke. Reload the page.
        </div>
      )
    }
    return this.props.children
  }
}

export default function App() {
  const navigate = useNavigate()
  const { pathname } = useLocation()

  useEffect(() => {
    captureRef()
  }, [])

  useEffect(() => {
    onRouteChange(pathname)
  }, [pathname])

  useEffect(() => {
    setAuthFailureHandler((kind) => {
      navigate(kind === 'admin' ? '/admin/login' : '/login', { replace: true })
    })
  }, [navigate])

  if (!getApiBaseUrl()) {
    return (
      <div className="p-4">
        <DevConfigError missing={['VITE_API_BASE_URL']} />
      </div>
    )
  }

  return (
    <ErrorBoundary>
      <CookieBanner />
      <Routes>
        <Route path="/" element={<LandingPage />} />
        <Route element={<RedirectIfSignedIn />}>
          <Route path="/signup" element={<SignupPage />} />
          <Route path="/login" element={<LoginPage />} />
        </Route>
        <Route path="/contact" element={<ContactPage />} />
        <Route path="/terms" element={<TermsPage />} />
        <Route path="/privacy" element={<PrivacyPage />} />
        <Route path="/auth/google" element={<GoogleCallbackPage />} />
        <Route element={<RequireSeller />}>
          <Route path="/app" element={<SellerLayout />}>
            <Route index element={<SellerDashboardPage />} />
            <Route path="products" element={<ProductsPage />} />
            <Route path="products/new" element={<AddProductsPage />} />
            <Route path="products/:id" element={<EditProductPage />} />
            <Route path="orders" element={<SellerOrdersPage />} />
            <Route path="orders/:id" element={<SellerOrderPage />} />
            <Route path="profile" element={<ProfilePage />} />
          </Route>
        </Route>
        <Route path="/p/:productId" element={<ProductPage />} />
        <Route path="/s/:storeSlug" element={<StorefrontPage />} />
        <Route path="/orders/:orderId" element={<OrderPage />} />
        <Route path="/admin/login" element={<AdminLoginPage />} />
        <Route element={<RequireAdmin />}>
          <Route path="/admin" element={<AdminPage />} />
          <Route path="/admin/email" element={<AdminEmailPage />} />
        </Route>
        <Route path="*" element={<NotFoundPage />} />
      </Routes>
    </ErrorBoundary>
  )
}
