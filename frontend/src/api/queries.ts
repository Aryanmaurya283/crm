import { QueryClient, useQuery } from '@tanstack/react-query'
import { useAuth } from '../stores/auth'
import type { Locale } from '../lib/format'
import { api } from './http'
import type { Settings, User } from './types'

/**
 * Server data is cached by TanStack Query: screens share one copy, refetch in the background and
 * after a change. Keys are arrays so related data can be invalidated together, e.g. ['deals'].
 */
export const queryClient = new QueryClient({
  defaultOptions: {
    queries: { staleTime: 30_000, retry: 1, refetchOnWindowFocus: true },
  },
})

/** Pipeline stages, lead sources, lost reasons: rarely change, so cached for 5 minutes. */
export function useSettings() {
  return useQuery({ queryKey: ['settings'], queryFn: () => api.get<Settings>('/settings'), staleTime: 300_000 })
}

/** Users the caller can see (admin: everyone, manager: team, rep: self). */
export function useUsers() {
  return useQuery({ queryKey: ['users'], queryFn: () => api.get<User[]>('/users'), staleTime: 300_000 })
}

export function useUserNames(): Map<number, string> {
  const { data } = useUsers()
  return new Map((data ?? []).map((u) => [u.id, u.name]))
}

/** The company's currency, locale and time zone, for formatting. */
export function useLocale(): Locale {
  const tenant = useAuth((s) => s.me?.tenant)
  return {
    currency: tenant?.currency ?? 'INR',
    locale: tenant?.locale ?? 'en-IN',
    timezone: tenant?.timezone ?? 'Asia/Kolkata',
  }
}
