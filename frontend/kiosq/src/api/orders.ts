import { request } from './client'
import type {
  BuyerActionResponse,
  CreateOrderRequest,
  CreateOrderResponse,
  InitiatePaymentResponse,
  OrderView,
  RecoverTokenRequest,
  RecoverTokenResponse,
  ReportIssueRequest,
  ReturnRulesResponse,
} from '../types/api'

const path = (orderId: string) => `/orders/${encodeURIComponent(orderId)}`

export const createOrder = (body: CreateOrderRequest) =>
  request<CreateOrderResponse>('/orders', { method: 'POST', body })

export const getOrder = (orderId: string) => request<OrderView>(path(orderId), { auth: 'order', orderId })

export const payOrder = (orderId: string) =>
  request<InitiatePaymentResponse>(`${path(orderId)}/pay`, { method: 'POST', auth: 'order', orderId })

export const confirmDelivery = (orderId: string) =>
  request<BuyerActionResponse>(`${path(orderId)}/confirm-delivery`, {
    method: 'POST',
    auth: 'order',
    orderId,
  })

export const getReturnRules = (orderId: string) =>
  request<ReturnRulesResponse>(`${path(orderId)}/return-rules`, { auth: 'order', orderId })

export const reportIssue = (orderId: string, body: ReportIssueRequest) =>
  request<BuyerActionResponse>(`${path(orderId)}/disputes`, {
    method: 'POST',
    body,
    auth: 'order',
    orderId,
  })

export const recoverToken = (orderId: string, body: RecoverTokenRequest) =>
  request<RecoverTokenResponse>(`${path(orderId)}/recover-token`, { method: 'POST', body })
