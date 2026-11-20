import { useCallback, useEffect, useState } from 'react'
import { ApiError } from '../api/client'

export type AsyncState<T> =
  | { status: 'loading' }
  | { status: 'error'; error: ApiError }
  | { status: 'ready'; data: T }

interface Settled<T> {
  deps: unknown[]
  nonce: number
  state: AsyncState<T>
}

function sameDeps(a: unknown[], b: unknown[]): boolean {
  return a.length === b.length && a.every((v, i) => Object.is(v, b[i]))
}

/**
 * Runs `load` on mount and whenever `deps` change. Results from older calls
 * (or after unmount) are ignored. `reload` runs it again.
 */
export function useAsync<T>(
  load: () => Promise<T>,
  deps: unknown[],
): { state: AsyncState<T>; reload: () => void } {
  const [nonce, setNonce] = useState(0)
  const [settled, setSettled] = useState<Settled<T> | null>(null)

  useEffect(() => {
    let cancelled = false
    load().then(
      (data) => {
        if (!cancelled) setSettled({ deps, nonce, state: { status: 'ready', data } })
      },
      (err: unknown) => {
        if (cancelled) return
        const error =
          err instanceof ApiError
            ? err
            : new ApiError(500, 'INTERNAL_ERROR', err instanceof Error ? err.message : 'Unknown error')
        setSettled({ deps, nonce, state: { status: 'error', error } })
      },
    )
    return () => {
      cancelled = true
    }
    // The caller owns `deps`; `load` is intentionally not a dependency.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [nonce, ...deps])

  const reload = useCallback(() => {
    setSettled(null)
    setNonce((n) => n + 1)
  }, [])

  const state: AsyncState<T> =
    settled && settled.nonce === nonce && sameDeps(settled.deps, deps)
      ? settled.state
      : { status: 'loading' }

  return { state, reload }
}
