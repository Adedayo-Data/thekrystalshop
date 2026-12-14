import { request } from './client'
import type {
  DashboardSummary,
  DeliverRequest,
  DeliverResponse,
  DispatchRequest,
  DispatchResponse,
  SellerOrderDetail,
  SellerOrderSummary,
  SellerProfile,
  UpdateProfileRequest,
} from '../types/api'

export const getDashboard = () => request<DashboardSummary>('/seller/dashboard', { auth: 'seller' })

export const getProfile = () => request<SellerProfile>('/seller/profile', { auth: 'seller' })

/** `stepUpToken` is the 5 minute pass from an emailed code. The server needs it only when payout details change. */
export const updateProfile = (body: UpdateProfileRequest, stepUpToken?: string) =>
  request<SellerProfile>('/seller/profile', {
    method: 'PUT',
    body,
    auth: 'seller',
    headers: stepUpToken ? { 'X-Step-Up-Token': stepUpToken } : undefined,
  })

export const listOrders = () => request<SellerOrderSummary[]>('/seller/orders', { auth: 'seller' })

export const getOrder = (id: string) =>
  request<SellerOrderDetail>(`/seller/orders/${encodeURIComponent(id)}`, { auth: 'seller' })

export const dispatchOrder = (id: string, body: DispatchRequest) =>
  request<DispatchResponse>(`/seller/orders/${encodeURIComponent(id)}/dispatch`, {
    method: 'POST',
    body,
    auth: 'seller',
  })

export const deliverOrder = (id: string, body: DeliverRequest) =>
  request<DeliverResponse>(`/seller/orders/${encodeURIComponent(id)}/deliver`, {
    method: 'POST',
    body,
    auth: 'seller',
  })
