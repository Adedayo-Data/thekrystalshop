import { request } from './client'
import type {
  AdminAuthResponse,
  AdminLoginRequest,
  LoginRequest,
  RegisterRequest,
  SellerAuthResponse,
} from '../types/api'

export const register = (body: RegisterRequest) =>
  request<SellerAuthResponse>('/auth/register', { method: 'POST', body })

export const login = (body: LoginRequest) =>
  request<SellerAuthResponse>('/auth/login', { method: 'POST', body })

export const adminLogin = (body: AdminLoginRequest) =>
  request<AdminAuthResponse>('/auth/admin/login', { method: 'POST', body })
