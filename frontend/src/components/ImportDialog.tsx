import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/http'
import type { ImportResult } from '../api/types'
import { Button, ErrorBox, Modal } from './ui'

/** Contacts from a spreadsheet: preview first (nothing saved), then import. */
export function ImportDialog({ onClose }: { onClose: () => void }) {
  const client = useQueryClient()
  const [file, setFile] = useState<File | null>(null)
  const [preview, setPreview] = useState<ImportResult | null>(null)
  const [done, setDone] = useState<ImportResult | null>(null)
  const run = useMutation({
    mutationFn: (dryRun: boolean) => {
      const form = new FormData()
      form.append('file', file!)
      return api.post<ImportResult>(`/imports/contacts?dryRun=${dryRun}`, form)
    },
    onSuccess: (result) => {
      if (result.dryRun) {
        setPreview(result)
      } else {
        setDone(result)
        void client.invalidateQueries({ queryKey: ['contacts'] })
        void client.invalidateQueries({ queryKey: ['accounts'] })
      }
    },
  })
  const shown = done ?? preview

  return (
    <Modal title="Import contacts from CSV" onClose={onClose}>
      <div className="space-y-4 text-sm">
        <p className="text-zinc-600">
          Columns: <b>First name</b> (or Name), Last name, Email, Phone, Job title, Company, Lead source. Up to 5,000 rows.
          Contacts whose email already exists are skipped; a company name links to an existing account or creates one.
        </p>
        {!done && (
          <input type="file" accept=".csv,text/csv" onChange={(e) => { setFile(e.target.files?.[0] ?? null); setPreview(null) }}
            className="block w-full text-sm file:mr-3 file:rounded-lg file:border-0 file:bg-zinc-100 file:px-3 file:py-2 file:text-sm file:font-medium" />
        )}
        <ErrorBox error={run.error} />
        {shown && (
          <div className="rounded-lg bg-zinc-50 p-3">
            <p className="font-medium">{shown.dryRun ? 'Preview (nothing saved yet)' : 'Imported'}</p>
            <ul className="mt-1 text-zinc-700">
              <li>{shown.created} contacts {shown.dryRun ? 'will be' : 'were'} created, {shown.accountsCreated} new companies</li>
              <li>{shown.duplicates} duplicates skipped</li>
              <li className={shown.failed ? 'text-red-600' : ''}>{shown.failed} rows with errors</li>
            </ul>
            {shown.errors.length > 0 && (
              <ul className="mt-2 max-h-32 overflow-y-auto text-xs text-red-700">
                {shown.errors.map((e) => <li key={e.line}>Line {e.line}: {e.message}</li>)}
              </ul>
            )}
          </div>
        )}
        <div className="flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose}>{done ? 'Close' : 'Cancel'}</Button>
          {!done && !preview && <Button disabled={!file || run.isPending} onClick={() => run.mutate(true)}>{run.isPending ? 'Checking…' : 'Preview'}</Button>}
          {!done && preview && <Button disabled={run.isPending || preview.created === 0} onClick={() => run.mutate(false)}>{run.isPending ? 'Importing…' : `Import ${preview.created}`}</Button>}
        </div>
      </div>
    </Modal>
  )
}
