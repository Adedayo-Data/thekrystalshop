import { request } from './client'
import type {
  ActivityRow,
  AudienceView,
  CampaignRequest,
  CampaignView,
  TestSendResponse,
  SourceRow,
  DisputeView,
  MarkPaidRequest,
  MarkPaidResponse,
  PayoutQueueItem,
  ResolveDisputeRequest,
} from '../types/api'

export const listPayouts = () => request<PayoutQueueItem[]>('/admin/payouts', { auth: 'admin' })

export const markPayoutPaid = (orderId: string, body: MarkPaidRequest) =>
  request<MarkPaidResponse>(`/admin/payouts/${encodeURIComponent(orderId)}/mark-paid`, {
    method: 'POST',
    body,
    auth: 'admin',
  })

export const listDisputes = (status?: string) =>
  request<DisputeView[]>(`/admin/disputes${status ? `?status=${encodeURIComponent(status)}` : ''}`, {
    auth: 'admin',
  })

export const resolveDispute = (id: string, body: ResolveDisputeRequest) =>
  request<DisputeView>(`/admin/disputes/${encodeURIComponent(id)}/resolve`, {
    method: 'POST',
    body,
    auth: 'admin',
  })

export const unlockPin = (orderId: string) =>
  request<void>(`/admin/orders/${encodeURIComponent(orderId)}/unlock-pin`, {
    method: 'POST',
    auth: 'admin',
  })

export const listActivity = () => request<ActivityRow[]>('/admin/activity', { auth: 'admin' })

export const listSources = () => request<SourceRow[]>('/admin/sources', { auth: 'admin' })

export const listCampaigns = () => request<CampaignView[]>('/admin/campaigns', { auth: 'admin' })

export const getCampaignAudience = () => request<AudienceView>('/admin/campaigns/audience', { auth: 'admin' })

export const sendCampaignTest = (body: CampaignRequest) =>
  request<TestSendResponse>('/admin/campaigns/test', { method: 'POST', body, auth: 'admin' })

export const sendCampaign = (body: CampaignRequest) =>
  request<CampaignView>('/admin/campaigns', { method: 'POST', body, auth: 'admin' })
