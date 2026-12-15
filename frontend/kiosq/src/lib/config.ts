/** Beta order cap in kobo (N50,000). Mirrors the backend default. */
export const BETA_CAP_KOBO = 5_000_000

/** The only place the sticker text is written. */
export const STICKER_LABEL = 'Transactions protected by Kiosq'
/** Label on the badge drawn onto shared pictures. */
export const WATERMARK_LABEL = 'Protected by Kiosq'
/** The public host shown in the badge and in warnings. Real links use the page origin. */
export const SITE_HOST = 'usekiosq.shop'
/** The public address used in canonical links and social previews. */
export const SITE_URL = 'https://usekiosq.shop'
/** Google Analytics measurement ID. Public by design. Loaded only after consent, on the pages listed in googleAnalytics.ts. */
export const GA_MEASUREMENT_ID = 'G-GWBRZHQF4B'
/** Invite link to the Kiosq WhatsApp community. */
export const WHATSAPP_COMMUNITY_URL = 'https://chat.whatsapp.com/LS3TRnuARpMDQoADCEGS6K'
/** Where buyers and sellers write for help. */
export const SUPPORT_EMAIL = 'support@usekiosq.shop'

function readEnv(value: unknown): string | undefined {
  if (typeof value !== 'string') return undefined
  const trimmed = value.trim()
  return trimmed === '' ? undefined : trimmed
}

/** API origin without a trailing slash, or undefined when not set. */
export function getApiBaseUrl(): string | undefined {
  return readEnv(import.meta.env.VITE_API_BASE_URL)?.replace(/\/+$/, '')
}

export function getCloudinaryCloudName(): string | undefined {
  return readEnv(import.meta.env.VITE_CLOUDINARY_CLOUD_NAME)
}

export function getCloudinaryUploadPreset(): string | undefined {
  return readEnv(import.meta.env.VITE_CLOUDINARY_UPLOAD_PRESET)
}
