import { useState } from 'react'
import { Link } from 'react-router-dom'
import { Avatar, Button, Card, ErrorBox, Field, Modal, PageHeader, Spinner } from '../../components/ui'
import { api } from '../../lib/api'
import { useAuth } from '../../lib/auth'
import { formatDate } from '../../lib/format'
import { useData } from '../../lib/useData'
import { Leaderboard } from './Leaderboard'
import { TargetsEditor } from './TargetsEditor'

export default function Team() {
  const { user: me } = useAuth()
  const users = useData(() => api.get('/users'), [])
  const team = useData(() => api.get('/admin/team'), [])
  const [editing, setEditing] = useState(null) // user, or {} for a new one

  const reload = () => {
    users.reload()
    team.reload()
  }

  return (
    <>
      <PageHeader title="Team" subtitle="Marketing persons and admins" actions={<Button onClick={() => setEditing({})}>+ Add marketing person</Button>} />
      <ErrorBox error={users.error} />

      <TargetsEditor onSaved={() => team.reload()} />

      <Card title="Performance this month" className="mb-6" bodyClassName="overflow-x-auto">
        {team.loading ? <Spinner /> : <Leaderboard rows={team.data?.leaderboard} />}
      </Card>

      <Card title="Accounts" bodyClassName="overflow-x-auto">
        {users.loading ? (
          <Spinner />
        ) : (
          <table className="w-full text-left text-sm">
            <thead className="border-b border-zinc-200 text-xs uppercase tracking-wide text-zinc-500">
              <tr>
                <th className="px-4 py-2 font-medium">Name</th>
                <th className="px-4 py-2 font-medium">Email</th>
                <th className="px-4 py-2 font-medium">Phone</th>
                <th className="px-4 py-2 font-medium">Role</th>
                <th className="px-4 py-2 font-medium">Status</th>
                <th className="px-4 py-2 font-medium">Joined</th>
                <th className="px-4 py-2" />
              </tr>
            </thead>
            <tbody className="divide-y divide-zinc-100">
              {users.data.map((u) => (
                <tr key={u.id} className="hover:bg-zinc-50">
                  <td className="px-4 py-2.5">
                    <div className="flex items-center gap-2 font-medium">
                      <Avatar name={u.name} size="h-7 w-7 text-[10px]" />
                      {u.role === 'MARKETING' ? <Link to={`/admin/team/${u.id}`} className="hover:text-zinc-600">{u.name}</Link> : u.name}
                    </div>
                  </td>
                  <td className="px-4 py-2.5 text-zinc-600">{u.email}</td>
                  <td className="px-4 py-2.5 text-zinc-600">{u.phone || '—'}</td>
                  <td className="px-4 py-2.5">{u.role === 'ADMIN' ? 'Admin' : 'Marketing'}</td>
                  <td className="px-4 py-2.5">
                    <span className={`rounded-full px-2 py-0.5 text-xs font-medium ${u.active ? 'bg-emerald-50 text-emerald-700' : 'bg-zinc-100 text-zinc-500'}`}>
                      {u.active ? 'Active' : 'Deactivated'}
                    </span>
                  </td>
                  <td className="px-4 py-2.5 text-zinc-500">{formatDate(u.createdAt)}</td>
                  <td className="px-4 py-2.5 text-right">
                    <Button size="sm" variant="ghost" onClick={() => setEditing(u)}>Edit</Button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </Card>

      {editing && (
        <UserModal
          user={editing.id ? editing : null}
          isSelf={editing.id === me.id}
          onClose={() => setEditing(null)}
          onSaved={() => {
            setEditing(null)
            reload()
          }}
        />
      )}
    </>
  )
}

function UserModal({ user, isSelf, onClose, onSaved }) {
  const [form, setForm] = useState({
    name: user?.name ?? '',
    email: user?.email ?? '',
    phone: user?.phone ?? '',
    password: '',
    role: user?.role ?? 'MARKETING',
    active: user?.active ?? true,
  })
  const [error, setError] = useState(null)
  const [saving, setSaving] = useState(false)
  const set = (field) => (e) => setForm((f) => ({ ...f, [field]: e.target.type === 'checkbox' ? e.target.checked : e.target.value }))

  async function submit(e) {
    e.preventDefault()
    setSaving(true)
    setError(null)
    try {
      if (user) await api.put(`/users/${user.id}`, form)
      else await api.post('/users', form)
      onSaved()
    } catch (err) {
      setError(err)
      setSaving(false)
    }
  }

  return (
    <Modal title={user ? `Edit ${user.name}` : 'Add team member'} onClose={onClose}>
      <form onSubmit={submit} className="space-y-3">
        <ErrorBox error={error} />
        <Field label="Full name *">
          <input className="input" value={form.name} onChange={set('name')} required autoFocus />
        </Field>
        <div className="grid grid-cols-2 gap-3">
          <Field label="Email (login) *">
            <input className="input" type="email" value={form.email} onChange={set('email')} required />
          </Field>
          <Field label="Phone">
            <input className="input" value={form.phone} onChange={set('phone')} />
          </Field>
        </div>
        <Field label={user ? 'New password (leave blank to keep)' : 'Password *'}>
          <input className="input" type="password" value={form.password} onChange={set('password')} required={!user} minLength={6} autoComplete="new-password" />
        </Field>
        {!user && (
          <Field label="Role">
            <select className="input" value={form.role} onChange={set('role')}>
              <option value="MARKETING">Marketing person</option>
              <option value="ADMIN">Admin</option>
            </select>
          </Field>
        )}
        {user && !isSelf && (
          <label className="flex items-center gap-2 text-sm">
            <input type="checkbox" checked={form.active} onChange={set('active')} className="h-4 w-4" />
            Active (deactivated users cannot log in; their clients and history are kept)
          </label>
        )}
        <div className="flex justify-end gap-2 pt-2">
          <Button variant="secondary" onClick={onClose}>Cancel</Button>
          <Button type="submit" disabled={saving}>{saving ? 'Saving…' : user ? 'Save' : 'Create account'}</Button>
        </div>
      </form>
    </Modal>
  )
}
