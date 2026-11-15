import { useSearchParams } from 'react-router-dom'
import { presetRange } from './ranges'

/**
 * The dashboard date range, kept in the URL (?from=…&to=…) so a filtered view can be bookmarked or
 * shared, and survives a page refresh. Defaults to this month.
 */
export function useRange() {
  const [params, setParams] = useSearchParams()
  const from = params.get('from')
  const to = params.get('to')
  const range = from && to ? { from, to } : presetRange('thisMonth')

  const setRange = (next) =>
    setParams(
      (current) => {
        const updated = new URLSearchParams(current)
        updated.set('from', next.from)
        updated.set('to', next.to)
        return updated
      },
      { replace: true },
    )

  return [range, setRange]
}
