import { request } from './client'

export interface ContactMessage {
  name: string
  contact: string
  orderId?: string
  message: string
  /** Hidden field. Real visitors leave it empty. */
  website: string
}

export const sendContactMessage = (body: ContactMessage) =>
  request<void>('/contact', { method: 'POST', body })
