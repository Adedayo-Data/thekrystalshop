import { getCloudinaryCloudName, getCloudinaryUploadPreset } from './config'

const UPLOAD_MARKER = '/image/upload/'
const PLACEHOLDER_PATH = '/image-unavailable.svg'
const MAX_CONCURRENT = 3

/** True only for https://res.cloudinary.com/<cloudName>/image/upload/... URLs. */
export function isCloudinaryUrl(url: string, cloudName: string): boolean {
  if (!cloudName) return false
  let parsed: URL
  try {
    parsed = new URL(url)
  } catch {
    return false
  }
  if (parsed.protocol !== 'https:') return false
  if (parsed.hostname !== 'res.cloudinary.com') return false
  if (parsed.username !== '' || parsed.password !== '' || parsed.port !== '') {
    return false
  }
  return parsed.pathname.startsWith(`/${cloudName}${UPLOAD_MARKER}`)
}

/**
 * Inserts f_auto,q_auto,w_<width>/ after /image/upload/. Returns a placeholder
 * path when the URL fails the Cloudinary check. cloudName defaults to the env value.
 */
export function deliveryUrl(
  url: string,
  width: number,
  cloudName: string = getCloudinaryCloudName() ?? '',
): string {
  if (!isCloudinaryUrl(url, cloudName)) return PLACEHOLDER_PATH
  const index = url.indexOf(UPLOAD_MARKER)
  if (index === -1) return PLACEHOLDER_PATH
  const head = url.slice(0, index + UPLOAD_MARKER.length)
  const tail = url.slice(index + UPLOAD_MARKER.length)
  return `${head}f_auto,q_auto,w_${Math.round(width)}/${tail}`
}

export function uploadsConfigured(): boolean {
  return Boolean(getCloudinaryCloudName() && getCloudinaryUploadPreset())
}

export interface UploadJob {
  id: string
  blob: Blob
}

export type UploadEvent =
  | { id: string; kind: 'progress'; percent: number }
  | { id: string; kind: 'done'; url: string }
  | { id: string; kind: 'failed'; reason: string }

function uploadOne(
  job: UploadJob,
  cloudName: string,
  preset: string,
  onEvent: (e: UploadEvent) => void,
): Promise<void> {
  return new Promise((resolve) => {
    let finished = false
    const fail = (reason: string) => {
      if (finished) return
      finished = true
      onEvent({ id: job.id, kind: 'failed', reason })
      resolve()
    }

    const xhr = new XMLHttpRequest()
    xhr.open('POST', `https://api.cloudinary.com/v1_1/${cloudName}/image/upload`)
    xhr.withCredentials = false
    xhr.responseType = 'text'

    xhr.upload.onprogress = (ev) => {
      if (!ev.lengthComputable || finished) return
      const percent = Math.min(100, Math.round((ev.loaded / ev.total) * 100))
      onEvent({ id: job.id, kind: 'progress', percent })
    }
    xhr.onerror = () => fail('Network problem. Check your data and try again.')
    xhr.ontimeout = () => fail('The upload took too long. Try again.')
    xhr.onabort = () => fail('The upload was cancelled.')
    xhr.onload = () => {
      if (xhr.status < 200 || xhr.status >= 300) {
        fail('The photo could not be uploaded. Try again.')
        return
      }
      let secureUrl: unknown
      try {
        secureUrl = (JSON.parse(xhr.responseText) as { secure_url?: unknown })
          .secure_url
      } catch {
        fail('The photo could not be uploaded. Try again.')
        return
      }
      if (typeof secureUrl !== 'string' || !isCloudinaryUrl(secureUrl, cloudName)) {
        fail('The photo could not be uploaded. Try again.')
        return
      }
      finished = true
      onEvent({ id: job.id, kind: 'done', url: secureUrl })
      resolve()
    }

    const form = new FormData()
    form.append('file', job.blob)
    form.append('upload_preset', preset)
    xhr.send(form)
  })
}

/** Uploads with at most 3 requests at once. A failed job never stops the others. */
export async function uploadAll(
  jobs: UploadJob[],
  onEvent: (e: UploadEvent) => void,
): Promise<void> {
  const cloudName = getCloudinaryCloudName()
  const preset = getCloudinaryUploadPreset()
  if (!cloudName || !preset) {
    for (const job of jobs) {
      onEvent({
        id: job.id,
        kind: 'failed',
        reason: 'Photo uploads are not set up.',
      })
    }
    return
  }

  let next = 0
  const worker = async () => {
    while (next < jobs.length) {
      const job = jobs[next++]
      await uploadOne(job, cloudName, preset, onEvent)
    }
  }
  const workers = Array.from(
    { length: Math.min(MAX_CONCURRENT, jobs.length) },
    () => worker(),
  )
  await Promise.all(workers)
}
