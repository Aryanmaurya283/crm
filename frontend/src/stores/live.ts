import { Client } from '@stomp/stompjs'
import { create } from 'zustand'
import { refreshSession, session } from '../api/http'
import type { FeedItem } from '../api/types'

/**
 * The live feed connection (STOMP over WebSocket). The server only ever pushes to this user's own
 * queue, already filtered to what their role may see. On every (re)connect the current access
 * token is sent, refreshed first if needed, so a long-open tab keeps working.
 */
interface LiveState {
  status: 'connecting' | 'live' | 'offline'
  items: FeedItem[]
  connect: () => void
  disconnect: () => void
}

const MAX_ITEMS = 100
let client: Client | null = null
const listeners = new Set<(item: FeedItem) => void>()

/** Lets data screens refresh themselves when relevant activity arrives. */
export function onLiveItem(listener: (item: FeedItem) => void): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

export const useLive = create<LiveState>((set) => ({
  status: 'offline',
  items: [],

  connect() {
    if (client) return
    const protocol = location.protocol === 'https:' ? 'wss' : 'ws'
    client = new Client({
      brokerURL: `${protocol}://${location.host}/ws`,
      reconnectDelay: 5000,
      heartbeatIncoming: 25000,
      heartbeatOutgoing: 25000,
      beforeConnect: async (c) => {
        set({ status: 'connecting' })
        const token = session.get() ?? (await refreshSession())
        c.connectHeaders = { Authorization: `Bearer ${token ?? ''}` }
      },
      onConnect: () => {
        set({ status: 'live' })
        client?.subscribe('/user/queue/feed', (message) => {
          const item = JSON.parse(message.body) as FeedItem
          set((s) => ({ items: [item, ...s.items.filter((i) => i.id !== item.id)].slice(0, MAX_ITEMS) }))
          listeners.forEach((l) => l(item))
        })
      },
      // A rejected token (expired) arrives as an ERROR frame: refresh before the next attempt
      onStompError: () => {
        set({ status: 'offline' })
        void refreshSession()
      },
      onWebSocketClose: () => set({ status: 'offline' }),
    })
    client.activate()
  },

  disconnect() {
    void client?.deactivate()
    client = null
    set({ status: 'offline', items: [] })
  },
}))
