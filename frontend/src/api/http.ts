/**
 * The one place the app talks to the API.
 *
 * The access token lives only in memory (never localStorage, where an injected script could read
 * it). When it expires, the request is retried once after a silent refresh, which uses the
 * HttpOnly session cookie the browser sends to /api/v1/auth only. Concurrent requests share a
 * single refresh, so a page firing ten requests does not rotate the session ten times.
 */

const BASE = '/api/v1'

/** An RFC 9457 problem from the API, with its stable machine-readable code. */
export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly fieldErrors: Record<string, string>
  readonly body: Record<string, unknown>

  constructor(status: number, body: Record<string, unknown>) {
    super(typeof body.detail === 'string' ? body.detail : `Request failed (${status})`)
    this.status = status
    this.code = typeof body.code === 'string' ? body.code : 'UNKNOWN'
    this.fieldErrors = (body.errors as Record<string, string>) ?? {}
    this.body = body
  }
}

let accessToken: string | null = null
let refreshing: Promise<string | null> | null = null
let onSessionLost: () => void = () => {}

export const session = {
  set(token: string | null) {
    accessToken = token
  },
  get() {
    return accessToken
  },
  onLost(handler: () => void) {
    onSessionLost = handler
  },
}

interface TokenResponse {
  accessToken: string
  expiresIn: number
}

/** Exchanges the session cookie for a new access token; null when there is no valid session. */
export function refreshSession(): Promise<string | null> {
  refreshing ??= fetch(`${BASE}/auth/refresh`, { method: 'POST', credentials: 'same-origin' })
    .then(async (res) => {
      if (!res.ok) return null
      const body = (await res.json()) as TokenResponse
      return body.accessToken
    })
    .catch(() => null)
    .then((token) => {
      accessToken = token
      return token
    })
    .finally(() => {
      refreshing = null
    })
  return refreshing
}

type Query = Record<string, string | number | boolean | null | undefined>

export function withQuery(path: string, query?: Query): string {
  if (!query) return path
  const params = new URLSearchParams()
  for (const [k, v] of Object.entries(query)) {
    if (v !== undefined && v !== null && v !== '') params.set(k, String(v))
  }
  const qs = params.toString()
  return qs ? `${path}?${qs}` : path
}

async function request<T>(method: string, path: string, body?: unknown, retried = false): Promise<T> {
  const headers: Record<string, string> = {}
  if (accessToken) headers.Authorization = `Bearer ${accessToken}`
  const isForm = body instanceof FormData
  if (body !== undefined && !isForm) headers['Content-Type'] = 'application/json'

  const res = await fetch(BASE + path, {
    method,
    headers,
    credentials: 'same-origin',
    body: body === undefined ? undefined : isForm ? body : JSON.stringify(body),
  })

  if (res.status === 401 && !retried && !path.startsWith('/auth/')) {
    const token = await refreshSession()
    if (token) return request<T>(method, path, body, true)
    onSessionLost()
  }
  if (res.status === 204) return undefined as T
  const text = await res.text()
  const data = text ? JSON.parse(text) : undefined
  if (!res.ok) throw new ApiError(res.status, data ?? {})
  return data as T
}

export const api = {
  get: <T>(path: string, query?: Query) => request<T>('GET', withQuery(path, query)),
  post: <T>(path: string, body?: unknown) => request<T>('POST', path, body),
  put: <T>(path: string, body?: unknown) => request<T>('PUT', path, body),
  delete: <T = void>(path: string) => request<T>('DELETE', path),
}

/** Downloads a file (CSV export) with the access token, then saves it with the server's file name. */
export async function download(path: string): Promise<void> {
  const go = () => fetch(BASE + path, { headers: accessToken ? { Authorization: `Bearer ${accessToken}` } : {} })
  let res = await go()
  if (res.status === 401 && (await refreshSession())) res = await go()
  if (!res.ok) throw new ApiError(res.status, await res.json().catch(() => ({})))
  const name = /filename="([^"]+)"/.exec(res.headers.get('Content-Disposition') ?? '')?.[1] ?? 'export.csv'
  const url = URL.createObjectURL(await res.blob())
  const a = Object.assign(document.createElement('a'), { href: url, download: name })
  a.click()
  URL.revokeObjectURL(url)
}
