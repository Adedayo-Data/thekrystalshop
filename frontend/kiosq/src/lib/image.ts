export const ALLOWED_TYPES = ['image/jpeg', 'image/png', 'image/webp']
export const MAX_BYTES = 5 * 1024 * 1024

/** Returns a plain-English error message, or null when the file is acceptable. */
export function validateImageFile(file: File): string | null {
  if (!ALLOWED_TYPES.includes(file.type)) {
    return 'Use a JPG, PNG or WebP photo.'
  }
  if (file.size > MAX_BYTES) {
    return 'This photo is bigger than 5 MB. Pick a smaller one.'
  }
  if (file.size === 0) {
    return 'This photo is empty. Pick another one.'
  }
  return null
}

interface Decoded {
  source: CanvasImageSource
  width: number
  height: number
  close: () => void
}

function loadWithImageElement(file: File): Promise<Decoded> {
  return new Promise((resolve, reject) => {
    const objectUrl = URL.createObjectURL(file)
    const img = new Image()
    img.onload = () => {
      resolve({
        source: img,
        width: img.naturalWidth,
        height: img.naturalHeight,
        close: () => URL.revokeObjectURL(objectUrl),
      })
    }
    img.onerror = () => {
      URL.revokeObjectURL(objectUrl)
      reject(new Error('Could not read this photo.'))
    }
    img.src = objectUrl
  })
}

async function decode(file: File): Promise<Decoded> {
  if (typeof createImageBitmap === 'function') {
    try {
      const bitmap = await createImageBitmap(file)
      return {
        source: bitmap,
        width: bitmap.width,
        height: bitmap.height,
        close: () => bitmap.close(),
      }
    } catch {
      // fall through to the Image element
    }
  }
  return loadWithImageElement(file)
}

function canvasToBlob(
  canvas: HTMLCanvasElement,
  type: string,
  quality: number,
): Promise<Blob | null> {
  return new Promise((resolve) => canvas.toBlob(resolve, type, quality))
}

/**
 * Scales the longest side to at most maxSide and re-encodes on a canvas.
 * Re-encoding drops EXIF data such as GPS. Uses WebP when the browser honours it, else JPEG.
 */
export async function resizeToBlob(
  file: File,
  maxSide = 1600,
  quality = 0.8,
): Promise<Blob> {
  const decoded = await decode(file)
  try {
    const { width, height } = decoded
    if (!width || !height) throw new Error('Could not read this photo.')
    const scale = Math.min(1, maxSide / Math.max(width, height))
    const w = Math.max(1, Math.round(width * scale))
    const h = Math.max(1, Math.round(height * scale))

    const canvas = document.createElement('canvas')
    canvas.width = w
    canvas.height = h
    const ctx = canvas.getContext('2d')
    if (!ctx) throw new Error('Could not process this photo.')
    ctx.drawImage(decoded.source, 0, 0, w, h)

    const webp = await canvasToBlob(canvas, 'image/webp', quality)
    if (webp && webp.type === 'image/webp') return webp
    const jpeg = await canvasToBlob(canvas, 'image/jpeg', quality)
    if (jpeg) return jpeg
    throw new Error('Could not process this photo.')
  } finally {
    decoded.close()
  }
}
