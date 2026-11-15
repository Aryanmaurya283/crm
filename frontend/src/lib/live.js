import { Client } from '@stomp/stompjs'
import { useEffect, useRef, useSyncExternalStore } from 'react'

// One shared STOMP connection per logged-in session; components subscribe to topics through it.
let client = null
const subscriptions = new Set()
let status = 'offline'
const statusListeners = new Set()

function setStatus(next) {
  status = next
  statusListeners.forEach((l) => l())
}

function attach(entry) {
  entry.handle = client.subscribe(entry.topic, (message) => entry.callback(JSON.parse(message.body)))
}

export function connectLive(token) {
  disconnectLive()
  const protocol = location.protocol === 'https:' ? 'wss' : 'ws'
  client = new Client({
    brokerURL: `${protocol}://${location.host}/ws`,
    connectHeaders: { Authorization: `Bearer ${token}` },
    reconnectDelay: 3000,
    onConnect: () => {
      setStatus('live')
      subscriptions.forEach(attach)
    },
    onWebSocketClose: () => setStatus(client?.active ? 'reconnecting' : 'offline'),
    onStompError: () => setStatus('reconnecting'),
  })
  setStatus('connecting')
  client.activate()
}

export function disconnectLive() {
  if (client) client.deactivate()
  client = null
  subscriptions.forEach((entry) => (entry.handle = null))
  setStatus('offline')
}

function subscribe(topic, callback) {
  const entry = { topic, callback, handle: null }
  subscriptions.add(entry)
  if (client?.connected) attach(entry)
  return () => {
    entry.handle?.unsubscribe()
    subscriptions.delete(entry)
  }
}

/** Calls onEvent for each message on topic; always uses the latest onEvent without resubscribing. */
export function useLiveTopic(topic, onEvent) {
  const ref = useRef(onEvent)
  useEffect(() => {
    ref.current = onEvent
  })
  useEffect(() => {
    if (!topic) return undefined
    return subscribe(topic, (payload) => ref.current(payload))
  }, [topic])
}

/** 'live' | 'connecting' | 'reconnecting' | 'offline' */
export function useLiveStatus() {
  return useSyncExternalStore(
    (listener) => {
      statusListeners.add(listener)
      return () => statusListeners.delete(listener)
    },
    () => status,
  )
}
