import { Download, Plus, Upload } from 'lucide-react'
import { useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { ClientFormModal } from '../components/ClientForm'
import { ImportModal } from '../components/ImportModal'
import { Button, Card, Empty, ErrorBox, PageHeader, Spinner, StageBadge } from '../components/ui'
import { api, qs } from '../lib/api'
import { useAuth } from '../lib/auth'
import { SOURCES, SOURCE_LABEL, STAGES, STAGE_LABEL, money, timeAgo } from '../lib/format'
import { downloadFile } from '../lib/files'
import { useData } from '../lib/useData'

export default function Clients() {
  const { isAdmin } = useAuth()
  const navigate = useNavigate()
  const [filters, setFilters] = useState({ q: '', stage: '', source: '', ownerId: '' })
  const clients = useData(() => api.get(`/clients${qs(filters)}`), [filters.q, filters.stage, filters.source, filters.ownerId])
  const team = useData(() => (isAdmin ? api.get('/users') : Promise.resolve([])), [isAdmin])
  const marketing = (team.data || []).filter((u) => u.role === 'MARKETING')
  const [adding, setAdding] = useState(false)
  const [importing, setImporting] = useState(false)
  const [exportError, setExportError] = useState(null)
  const set = (field) => (e) => setFilters((f) => ({ ...f, [field]: e.target.value }))

  const list = clients.data || []
  return (
    <>
      <PageHeader
        title={isAdmin ? 'All clients' : 'My clients'}
        subtitle={`${list.length} shown`}
        actions={
          <>
            <Button variant="secondary" onClick={() => downloadFile(`/clients/export.csv${qs(filters)}`, 'clients.csv').catch(setExportError)}>
              <Download size={15} /> Export
            </Button>
            <Button variant="secondary" onClick={() => setImporting(true)}>
              <Upload size={15} /> Import
            </Button>
            <Button onClick={() => setAdding(true)} disabled={isAdmin && !marketing.some((u) => u.active)}>
              <Plus size={15} /> Add client
            </Button>
          </>
        }
      />

      <div className="mb-4 flex flex-wrap gap-2">
        <input className="input max-w-xs" placeholder="Search name, company, email, phone…" value={filters.q} onChange={set('q')} />
        <select className="input w-40" value={filters.stage} onChange={set('stage')}>
          <option value="">All stages</option>
          {STAGES.map((s) => (
            <option key={s} value={s}>{STAGE_LABEL[s]}</option>
          ))}
        </select>
        <select className="input w-44" value={filters.source} onChange={set('source')}>
          <option value="">All sources</option>
          {SOURCES.map((s) => (
            <option key={s} value={s}>{SOURCE_LABEL[s]}</option>
          ))}
        </select>
        {isAdmin && (
          <select className="input w-48" value={filters.ownerId} onChange={set('ownerId')}>
            <option value="">All marketing persons</option>
            {marketing.map((u) => (
              <option key={u.id} value={u.id}>{u.name}</option>
            ))}
          </select>
        )}
      </div>

      <ErrorBox error={clients.error || exportError} />
      <Card bodyClassName="overflow-x-auto">
        {clients.loading ? (
          <Spinner />
        ) : !list.length ? (
          <Empty>No clients match these filters</Empty>
        ) : (
          <table className="w-full text-left text-sm">
            <thead className="border-b border-zinc-200 bg-zinc-50 text-xs text-zinc-500">
              <tr>
                <th className="px-4 py-2.5 font-medium">Name</th>
                <th className="px-4 py-2.5 font-medium">Stage</th>
                <th className="px-4 py-2.5 font-medium">Source</th>
                <th className="px-4 py-2.5 text-right font-medium">Deal value</th>
                <th className="px-4 py-2.5 font-medium">Contact</th>
                {isAdmin && <th className="px-4 py-2.5 font-medium">Owner</th>}
                <th className="px-4 py-2.5 font-medium">Updated</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-zinc-100">
              {list.map((c) => (
                <tr key={c.id} onClick={() => navigate(`/clients/${c.id}`)} className="cursor-pointer hover:bg-zinc-50">
                  <td className="px-4 py-2.5">
                    <Link to={`/clients/${c.id}`} className="font-medium text-zinc-900 hover:text-zinc-600" onClick={(e) => e.stopPropagation()}>{c.name}</Link>
                    {c.company && <div className="text-xs text-zinc-500">{c.company}</div>}
                  </td>
                  <td className="px-4 py-2.5"><StageBadge stage={c.stage} /></td>
                  <td className="px-4 py-2.5 text-zinc-600">{SOURCE_LABEL[c.source]}</td>
                  <td className="px-4 py-2.5 text-right tabular-nums">
                    {c.stage === 'CLIENT' ? (
                      <span className="font-medium">{money(c.closedValue)}</span>
                    ) : (
                      <span className="text-zinc-600">{money(c.expectedValue)}</span>
                    )}
                  </td>
                  <td className="px-4 py-2.5 text-zinc-600">
                    <div>{c.phone}</div>
                    <div className="text-xs text-zinc-500">{c.email}</div>
                  </td>
                  {isAdmin && <td className="px-4 py-2.5 text-zinc-600">{c.ownerName}</td>}
                  <td className="whitespace-nowrap px-4 py-2.5 text-zinc-500">{timeAgo(c.updatedAt)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </Card>

      {importing && (
        <ImportModal
          marketingPersons={marketing.filter((u) => u.active)}
          onClose={() => setImporting(false)}
          onImported={() => clients.reload()}
        />
      )}
      {adding && (
        <ClientFormModal
          marketingPersons={marketing.filter((u) => u.active)}
          onClose={() => setAdding(false)}
          onSaved={(saved) => navigate(`/clients/${saved.id}`)}
        />
      )}
    </>
  )
}
