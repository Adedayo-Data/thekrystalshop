/** Beta order cap in kobo (N50,000). Mirrors the backend default. */
export const BETA_CAP_KOBO = 5_000_000

/** The only place the sticker text is written. */
export const STICKER_LABEL = 'Pay Safe with Kiosq'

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
