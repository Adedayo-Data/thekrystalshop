import { request } from './client'
import type {
  AdminAuthResponse,
  AdminLoginRequest,
  LoginRequest,
  OtpVerifyBody,
  RegisterRequest,
  SellerAuthResponse,
  StepUpResponse,
} from '../types/api'

/** Password sign-up. Kept for one release; the sign-up page now uses an emailed code. */
export const register = (body: RegisterRequest) =>
  request<SellerAuthResponse>('/auth/register', { method: 'POST', body, cookies: true })

/** Password sign-in. Kept for one release for sellers who already have a password. */
export const login = (body: LoginRequest) =>
  request<SellerAuthResponse>('/auth/login', { method: 'POST', body, cookies: true })

export const adminLogin = (body: AdminLoginRequest) =>
  request<AdminAuthResponse>('/auth/admin/login', { method: 'POST', body })

/** Swaps the one-time code from the Google callback for a Kiosq login. */
export const googleExchange = (code: string) =>
  request<SellerAuthResponse>('/auth/google/exchange', { method: 'POST', body: { code }, cookies: true })

/** Emails a 6-digit code. The answer is the same whether or not the email has an account. */
export const requestLoginCode = (email: string) =>
  request<Record<string, never>>('/auth/otp/request', { method: 'POST', body: { email } })

/** Checks the code. A new email becomes a seller only here, after the right code. */
export const verifyLoginCode = (body: OtpVerifyBody) =>
  request<SellerAuthResponse>('/auth/otp/verify', { method: 'POST', body, cookies: true })

/** Ends this device's session. The refresh cookie travels with the call. */
export const logout = () => request<void>('/auth/logout', { method: 'POST', cookies: true })

/** Ends the session on every device. */
export const logoutAll = () =>
  request<void>('/auth/logout-all', { method: 'POST', auth: 'seller', cookies: true })

/** Emails a code to the signed-in seller before a sensitive change such as payout details. */
export const requestStepUpCode = () =>
  request<Record<string, never>>('/auth/step-up/request', { method: 'POST', auth: 'seller' })

/** Trades the emailed code for a pass that lasts 5 minutes. Send it as X-Step-Up-Token. */
export const verifyStepUpCode = (code: string) =>
  request<StepUpResponse>('/auth/step-up/verify', { method: 'POST', body: { code }, auth: 'seller' })
