import { useCallback, useEffect, useRef, useState } from 'react'
import { ApiError } from '../api/client'
import type { AsyncState } from './useAsync'

/**
 * Like useAsync, but refreshes quietly every `intervalMs` while the tab is visible. A background refresh keeps the
 * old data on screen and ignores errors. Polling stops for good after a 401, 403 or 429 so it never loops on a
 * refusal. `reload` shows the loading state again.
 */
export function usePolledAsync<T>(
  load: () => Promise<T>,
  intervalMs = 25_000,
): { state: AsyncState<T>; reload: () => void } {
  const [state, setState] = useState<AsyncState<T>>({ status: 'loading' })
  const loadRef = useRef(load)
  const stopped = useRef(false)
  const [nonce, setNonce] = useState(0)

  useEffect(() => {
    loadRef.current = load
  })

  useEffect(() => {
    let cancelled = false
    stopped.current = false

    const run = (silent: boolean) => {
      loadRef.current().then(
        (data) => {
          if (!cancelled) setState({ status: 'ready', data })
        },
        (err: unknown) => {
          if (cancelled) return
          const error =
            err instanceof ApiError ? err : new ApiError(500, 'INTERNAL_ERROR', 'Unknown error')
          if ([401, 403, 429].includes(error.status)) stopped.current = true
          if (!silent) setState({ status: 'error', error })
        },
      )
    }

    run(false)
    const tick = () => {
      if (!stopped.current && document.visibilityState === 'visible') run(true)
    }
    const timer = window.setInterval(tick, intervalMs)
    document.addEventListener('visibilitychange', tick)
    return () => {
      cancelled = true
      window.clearInterval(timer)
      document.removeEventListener('visibilitychange', tick)
    }
  }, [nonce, intervalMs])

  const reload = useCallback(() => {
    setState({ status: 'loading' })
    setNonce((n) => n + 1)
  }, [])

  return { state, reload }
}
