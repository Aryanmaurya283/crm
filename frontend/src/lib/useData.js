import { useCallback, useEffect, useRef, useState } from 'react'

/**
 * Loads data with fetcher() and re-runs when deps change. reload() refetches without
 * blanking the current data, so live refreshes don't flash a spinner.
 */
export function useData(fetcher, deps) {
  const [data, setData] = useState(null)
  const [error, setError] = useState(null)
  const [loading, setLoading] = useState(true)
  const fetcherRef = useRef(fetcher)
  // Runs before the load effect below, so reloads always use the latest fetcher
  useEffect(() => {
    fetcherRef.current = fetcher
  })
  const requestId = useRef(0)

  const reload = useCallback(() => {
    const id = ++requestId.current
    return fetcherRef
      .current()
      .then((result) => {
        if (id === requestId.current) {
          setData(result)
          setError(null)
        }
      })
      .catch((e) => id === requestId.current && setError(e))
      .finally(() => id === requestId.current && setLoading(false))
  }, [])

  useEffect(() => {
    setLoading(true)
    reload()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, deps)

  return { data, error, loading, reload, setData }
}

/** Debounces bursts of live events into one refresh. */
export function useDebounced(fn, delay = 600) {
  const timer = useRef(null)
  const fnRef = useRef(fn)
  useEffect(() => {
    fnRef.current = fn
  })
  useEffect(() => () => clearTimeout(timer.current), [])
  return useCallback(() => {
    clearTimeout(timer.current)
    timer.current = setTimeout(() => fnRef.current(), delay)
  }, [delay])
}
