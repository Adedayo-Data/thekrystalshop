import type { ApiError } from '../api/client'
import { BETA_CAP_KOBO } from './config'
import { formatNaira } from './money'

const GENERIC_RETRY = 'Something went wrong on our side. Try again.'

/**
 * User-facing message for an API error. `context` lets a flow override a
 * message: 'login' (401), 'code' (401, emailed code), 'recover-token' (403).
 */
export function messageFor(error: ApiError, context?: string): string {
  switch (error.code) {
    case 'NETWORK_ERROR':
      return 'No connection. Check your data and try again.'
    case 'VALIDATION_ERROR':
    case 'CONFLICT':
      return error.message
    case 'UNAUTHORIZED':
      // For an emailed code the server's own words are the clearest ("not right or has expired").
      if (context === 'code') return error.message
      return context === 'login' ? 'Wrong details, try again' : 'Please sign in again.'
    case 'STEP_UP_REQUIRED':
      return 'Confirm it is you with the code we email you, then try again.'
    case 'FORBIDDEN':
      return context === 'recover-token'
        ? 'We could not match that phone number'
        : 'You are not allowed to do this.'
    case 'RATE_LIMITED':
      return 'Too many tries, wait a minute'
    case 'NOT_FOUND':
    case 'PRODUCT_NOT_FOUND':
      return 'We could not find that.'
    case 'INVALID_TRANSITION':
      return 'This order has already moved on. Refresh to see where it is.'
    case 'ORDER_EXPIRED':
      return 'This order was not paid in time. Start again from the product link.'
    case 'ORDER_LIMIT_EXCEEDED':
      return `Orders are limited to ${formatNaira(BETA_CAP_KOBO)} during the beta.`
    case 'PRODUCT_LIMIT_EXCEEDED':
      return 'You can have at most 20 products.'
    case 'PAYMENT_INITIATION_UNAVAILABLE':
      return 'We could not start the payment. Try again.'
    case 'PAYMENT_VERIFICATION_UNAVAILABLE':
      return 'We could not check your payment yet. Try again in a moment.'
    case 'PAYMENT_NOT_CONFIRMED':
      return 'We have not confirmed your payment yet.'
    case 'PAYMENT_REFERENCE_IN_USE':
      return 'This payment was already used. Contact support.'
    case 'PIN_INCORRECT':
      return 'That PIN is not right'
    case 'ORDER_LOCKED':
      return 'This order is locked after 5 wrong tries. Contact Kiosq support to unlock it.'
    case 'PHOTOS_REQUIRED':
      return 'Add at least one photo for this reason.'
    case 'INSPECTION_WINDOW_CLOSED':
      return 'The time to report an issue has ended.'
    case 'TRANSFER_REFERENCE_CONFLICT':
      return 'That reference is already used.'
    case 'DISPUTE_ALREADY_RESOLVED':
      return 'This issue is already resolved.'
    case 'INVALID_FEE_CONFIGURATION':
    case 'INTERNAL_ERROR':
    default:
      return GENERIC_RETRY
  }
}
