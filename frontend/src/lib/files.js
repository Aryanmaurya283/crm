import { ApiError, tokenStore } from './api'

/**
 * Downloads an authenticated file. A plain <a href> can't send the Authorization header, so the file
 * is fetched, turned into a blob URL and saved under the server's suggested name.
 */
export async function downloadFile(path, fallbackName) {
  const res = await fetch(`/api${path}`, { headers: { Authorization: `Bearer ${tokenStore.get()}` } })
  if (!res.ok) {
    const data = await res.json().catch(() => null)
    throw new ApiError(res.status, data?.message || `Download failed (${res.status})`)
  }
  const disposition = res.headers.get('Content-Disposition') || ''
  const name = /filename="?([^";]+)"?/.exec(disposition)?.[1] || fallbackName
  const url = URL.createObjectURL(await res.blob())
  const link = Object.assign(document.createElement('a'), { href: url, download: name })
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}

/** Uploads a multipart form; the browser sets the multipart boundary header itself. */
export async function uploadFile(path, formData) {
  const res = await fetch(`/api${path}`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${tokenStore.get()}` },
    body: formData,
  })
  const data = await res.json().catch(() => null)
  if (!res.ok) throw new ApiError(res.status, data?.message || `Upload failed (${res.status})`)
  return data
}
