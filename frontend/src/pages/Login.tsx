import { ArrowRight, Handshake, Radio, Sprout, Target } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { ApiError } from '../api/http'
import { BRAND_NAME, BRAND_TAGLINE, Logo } from '../brand'
import { Button, ErrorBox, Field } from '../components/ui'
import { useAuth } from '../stores/auth'

const STAGES = [
  { icon: Target, label: 'Lead', text: 'Capture every enquiry the moment it comes in.', color: 'text-[#5aa2f0] bg-[#2a78d6]/15' },
  { icon: Sprout, label: 'Prospect', text: 'Log calls, meetings and follow-ups as you nurture.', color: 'text-[#f4925f] bg-[#eb6834]/15' },
  { icon: Handshake, label: 'Client', text: 'Close the deal and record what it was worth.', color: 'text-[#3dd39c] bg-[#1baf7a]/15' },
]

export default function Login() {
  const login = useAuth((s) => s.login)
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  async function submit(e: FormEvent) {
    e.preventDefault()
    setBusy(true)
    setError(null)
    try {
      await login(email, password)
    } catch (err) {
      setError(message(err))
      setBusy(false)
    }
  }

  return (
    <div className="grid min-h-screen lg:grid-cols-[1.1fr_1fr]">
      <aside className="relative hidden overflow-hidden bg-zinc-950 px-12 py-10 text-zinc-300 lg:flex lg:flex-col">
        <div
          aria-hidden="true"
          className="pointer-events-none absolute inset-0 opacity-[0.15]"
          style={{
            backgroundImage: 'linear-gradient(#3f3f46 1px, transparent 1px), linear-gradient(90deg, #3f3f46 1px, transparent 1px)',
            backgroundSize: '44px 44px',
            maskImage: 'radial-gradient(ellipse at 30% 40%, black 20%, transparent 75%)',
          }}
        />
        <Logo tone="light" size={36} />
        <div className="relative my-auto max-w-md">
          <h1 className="text-[34px] font-semibold leading-[1.15] tracking-tight text-white">Turn leads into clients, and see it happen.</h1>
          <p className="mt-4 text-[15px] leading-relaxed text-zinc-400">{BRAND_TAGLINE}</p>
          <ol className="mt-10 space-y-1">
            {STAGES.map(({ icon: Icon, label, text, color }, i) => (
              <li key={label} className="flex gap-4">
                <div className="flex flex-col items-center">
                  <span className={`flex h-9 w-9 items-center justify-center rounded-lg ${color}`}>
                    <Icon size={18} strokeWidth={1.75} />
                  </span>
                  {i < STAGES.length - 1 && <span className="my-1 h-6 w-px bg-zinc-800" />}
                </div>
                <div className="pt-1.5">
                  <div className="text-sm font-medium text-white">{label}</div>
                  <div className="text-sm text-zinc-500">{text}</div>
                </div>
              </li>
            ))}
          </ol>
        </div>
        <div className="relative flex items-center gap-2 text-xs text-zinc-500">
          <Radio size={14} className="text-emerald-400" />
          Managers see team activity live, as it happens.
        </div>
      </aside>

      <main className="flex items-center justify-center bg-white px-6 py-12">
        <form onSubmit={submit} className="w-full max-w-sm">
          <div className="mb-8 lg:hidden"><Logo /></div>
          <h2 className="text-2xl font-semibold tracking-tight">Welcome back</h2>
          <p className="mt-1.5 text-sm text-zinc-500">Sign in to your {BRAND_NAME} account.</p>
          <div className="mt-8 space-y-4">
            <ErrorBox error={error} />
            <Field label="Work email">
              <input className="input py-2.5" type="email" value={email} onChange={(e) => setEmail(e.target.value)} placeholder="you@company.com" required autoFocus autoComplete="username" />
            </Field>
            <Field label="Password">
              <input className="input py-2.5" type="password" value={password} onChange={(e) => setPassword(e.target.value)} placeholder="••••••••" required autoComplete="current-password" />
            </Field>
            <Button type="submit" className="w-full py-2.5" disabled={busy}>
              {busy ? 'Signing in…' : <>Sign in <ArrowRight size={15} /></>}
            </Button>
          </div>
          <p className="mt-8 text-xs leading-relaxed text-zinc-400">
            Accounts are created by your administrator. Forgot your password? Ask your admin to reset it.
          </p>
        </form>
      </main>
    </div>
  )
}

function message(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.status === 429) return 'Too many attempts. Wait a few minutes and try again.'
    if (err.status === 401) return 'Wrong email or password.'
    return err.message
  }
  return 'Cannot reach the server. Is the backend running?'
}
