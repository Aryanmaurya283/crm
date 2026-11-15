import { CircleAlert, CircleCheck, Download, FileUp } from 'lucide-react'
import { useState } from 'react'
import { useAuth } from '../lib/auth'
import { downloadFile, uploadFile } from '../lib/files'
import { Button, ErrorBox, Field, Modal } from './ui'

/** Upload a CSV of leads; shows how many were imported and why any rows were skipped. */
export function ImportModal({ marketingPersons = [], onClose, onImported }) {
  const { isAdmin } = useAuth()
  const [file, setFile] = useState(null)
  const [ownerId, setOwnerId] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(null)
  const [result, setResult] = useState(null)

  async function submit(e) {
    e.preventDefault()
    setBusy(true)
    setError(null)
    const form = new FormData()
    form.append('file', file)
    if (isAdmin && ownerId) form.append('ownerId', ownerId)
    try {
      const r = await uploadFile('/clients/import', form)
      setResult(r)
      if (r.imported > 0) onImported()
    } catch (err) {
      setError(err)
    } finally {
      setBusy(false)
    }
  }

  return (
    <Modal title="Import leads from CSV" onClose={onClose}>
      {result ? (
        <div className="space-y-4">
          <div className="flex items-center gap-3 rounded-lg bg-emerald-50 p-3 text-sm text-emerald-800">
            <CircleCheck size={18} />
            <span><strong>{result.imported}</strong> imported{result.skipped > 0 && <>, <strong>{result.skipped}</strong> skipped</>}</span>
          </div>
          {result.errors.length > 0 && (
            <div>
              <div className="mb-2 text-sm font-medium">Rows that were skipped</div>
              <ul className="max-h-60 space-y-1 overflow-y-auto rounded-lg border border-zinc-200 p-2 text-sm">
                {result.errors.map((e) => (
                  <li key={e.line} className="flex gap-2">
                    <span className="shrink-0 font-mono text-xs leading-5 text-zinc-400">Row {e.line}</span>
                    <span className="text-zinc-700">{e.message}</span>
                  </li>
                ))}
              </ul>
              {result.skipped > result.errors.length && (
                <p className="mt-1 text-xs text-zinc-500">…and {result.skipped - result.errors.length} more.</p>
              )}
            </div>
          )}
          <div className="flex justify-end"><Button onClick={onClose}>Done</Button></div>
        </div>
      ) : (
        <form onSubmit={submit} className="space-y-4">
          <ErrorBox error={error} />
          <p className="text-sm text-zinc-600">
            One lead per row. Only <strong>Name</strong> is required; Company, Email, Phone, Stage, Source, Expected value
            {isAdmin && ', Owner email'} and Notes are optional. Rows with an email or phone that already exists are skipped.
          </p>
          <button type="button" onClick={() => downloadFile('/clients/import-template.csv', 'template.csv').catch(setError)} className="inline-flex items-center gap-1.5 text-sm link">
            <Download size={14} /> Download the template
          </button>

          <label className="flex cursor-pointer flex-col items-center gap-2 rounded-xl border-2 border-dashed border-zinc-300 px-4 py-8 text-center transition hover:border-zinc-400 hover:bg-zinc-50">
            <FileUp size={24} strokeWidth={1.5} className="text-zinc-400" />
            <span className="text-sm font-medium">{file ? file.name : 'Choose a .csv file'}</span>
            <span className="text-xs text-zinc-500">Up to 5,000 rows · 2 MB. Save Excel sheets as "CSV UTF-8".</span>
            <input type="file" accept=".csv,text/csv" className="sr-only" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
          </label>

          {isAdmin && (
            <Field label="Default owner (for rows without an Owner email)">
              <select className="input" value={ownerId} onChange={(e) => setOwnerId(e.target.value)}>
                <option value="">None, every row must name its owner</option>
                {marketingPersons.map((u) => (
                  <option key={u.id} value={u.id}>{u.name}</option>
                ))}
              </select>
            </Field>
          )}

          {!isAdmin && (
            <p className="flex items-center gap-1.5 text-xs text-zinc-500"><CircleAlert size={13} /> Imported leads will be assigned to you.</p>
          )}
          <div className="flex justify-end gap-2">
            <Button variant="secondary" onClick={onClose}>Cancel</Button>
            <Button type="submit" disabled={!file || busy}>{busy ? 'Importing…' : 'Import'}</Button>
          </div>
        </form>
      )}
    </Modal>
  )
}
