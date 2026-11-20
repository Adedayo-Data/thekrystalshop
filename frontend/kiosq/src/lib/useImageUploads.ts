import { useCallback, useEffect, useRef, useState } from 'react'
import { uploadAll, type UploadEvent, type UploadJob } from './cloudinary'
import { resizeToBlob, validateImageFile } from './image'

export type PhotoStatus = 'ready' | 'preparing' | 'uploading' | 'done' | 'failed'

export interface PhotoItem {
  id: string
  file: File
  previewUrl: string
  status: PhotoStatus
  percent: number
  url?: string
  error?: string
}

let counter = 0
function nextId(): string {
  counter += 1
  return `photo-${Date.now()}-${counter}`
}

/**
 * Holds picked photos, validates, resizes and uploads them to Cloudinary.
 * Uploads run for photos that are not done yet, so calling upload() again
 * retries only the failed ones.
 */
export function useImageUploads() {
  const [items, setItems] = useState<PhotoItem[]>([])
  const [busy, setBusy] = useState(false)
  const itemsRef = useRef<PhotoItem[]>([])
  const busyRef = useRef(false)

  const commit = useCallback((next: PhotoItem[]) => {
    itemsRef.current = next
    setItems(next)
  }, [])

  const patch = useCallback(
    (id: string, changes: Partial<PhotoItem>) => {
      commit(
        itemsRef.current.map((it) => (it.id === id ? { ...it, ...changes } : it)),
      )
    },
    [commit],
  )

  useEffect(() => {
    return () => {
      for (const it of itemsRef.current) URL.revokeObjectURL(it.previewUrl)
    }
  }, [])

  /** Adds valid files up to maxCount. Returns plain-English messages for rejected files. */
  const addFiles = useCallback(
    (files: File[], maxCount: number): string[] => {
      const problems: string[] = []
      const accepted: PhotoItem[] = []
      let room = maxCount - itemsRef.current.length
      for (const file of files) {
        const problem = validateImageFile(file)
        if (problem) {
          problems.push(`${file.name}: ${problem}`)
          continue
        }
        if (room <= 0) {
          problems.push(`You can add up to ${maxCount} photo${maxCount === 1 ? '' : 's'}.`)
          break
        }
        room -= 1
        accepted.push({
          id: nextId(),
          file,
          previewUrl: URL.createObjectURL(file),
          status: 'ready',
          percent: 0,
        })
      }
      if (accepted.length > 0) commit([...itemsRef.current, ...accepted])
      return problems
    },
    [commit],
  )

  const remove = useCallback(
    (id: string) => {
      if (busyRef.current) return
      const target = itemsRef.current.find((it) => it.id === id)
      if (target) URL.revokeObjectURL(target.previewUrl)
      commit(itemsRef.current.filter((it) => it.id !== id))
    },
    [commit],
  )

  const reset = useCallback(() => {
    for (const it of itemsRef.current) URL.revokeObjectURL(it.previewUrl)
    commit([])
  }, [commit])

  /**
   * Uploads every photo that is not done. Resolves with the URLs in picking
   * order when all photos are done, or null when some failed.
   */
  const upload = useCallback(async (): Promise<string[] | null> => {
    if (busyRef.current) return null
    const pending = itemsRef.current.filter((it) => it.status !== 'done')
    busyRef.current = true
    setBusy(true)
    try {
      const jobs: UploadJob[] = []
      for (const it of pending) {
        patch(it.id, { status: 'preparing', percent: 0, error: undefined })
      }
      for (const it of pending) {
        try {
          const blob = await resizeToBlob(it.file)
          jobs.push({ id: it.id, blob })
          patch(it.id, { status: 'uploading' })
        } catch (err) {
          patch(it.id, {
            status: 'failed',
            error: err instanceof Error ? err.message : 'Could not process this photo.',
          })
        }
      }
      await uploadAll(jobs, (e: UploadEvent) => {
        if (e.kind === 'progress') patch(e.id, { status: 'uploading', percent: e.percent })
        else if (e.kind === 'done') {
          patch(e.id, { status: 'done', percent: 100, url: e.url, error: undefined })
        } else patch(e.id, { status: 'failed', error: e.reason })
      })
    } finally {
      busyRef.current = false
      setBusy(false)
    }
    const all = itemsRef.current
    if (all.length > 0 && all.every((it) => it.status === 'done')) {
      return all.map((it) => it.url as string)
    }
    return null
  }, [patch])

  const urls = items.filter((it) => it.status === 'done').map((it) => it.url as string)
  const failedCount = items.filter((it) => it.status === 'failed').length
  const allDone = items.length > 0 && items.every((it) => it.status === 'done')

  return { items, busy, urls, failedCount, allDone, addFiles, remove, reset, upload }
}

export type ImageUploads = ReturnType<typeof useImageUploads>
