import { fetchWithAuth } from '../api/client'
import type { TimerSnapshot } from '../api/timer'
import type { RunFinishedEvent } from '../runs/runNotifications'

export interface SseEvent {
  event: string
  data: string
}

export class SseParser {
  private buffer = ''
  private pendingCr = false
  private eventName = ''
  private dataLines: string[] = []
  private readonly onEvent: (event: SseEvent) => void

  constructor(onEvent: (event: SseEvent) => void) {
    this.onEvent = onEvent
  }

  feed(chunk: string): void {
    if (chunk.length === 0) return

    let text = chunk
    if (this.pendingCr) {
      this.pendingCr = false
      if (text.startsWith('\n')) {
        text = text.slice(1)
        if (text.length === 0) return
      }
    }

    if (text.endsWith('\r')) {
      this.pendingCr = true
    }

    this.buffer += text.replace(/\r\n/g, '\n').replace(/\r/g, '\n')

    let newlineIndex = this.buffer.indexOf('\n')
    while (newlineIndex !== -1) {
      const line = this.buffer.slice(0, newlineIndex)
      this.buffer = this.buffer.slice(newlineIndex + 1)
      this.processLine(line)
      newlineIndex = this.buffer.indexOf('\n')
    }
  }

  flush(): void {
    this.pendingCr = false
    if (this.buffer.length > 0) {
      this.processLine(this.buffer)
      this.buffer = ''
    }
    this.dispatch()
  }

  private processLine(line: string): void {
    if (line === '') {
      this.dispatch()
      return
    }
    if (line.startsWith(':')) {
      return
    }
    const colonIndex = line.indexOf(':')
    const field = colonIndex === -1 ? line : line.slice(0, colonIndex)
    let value = colonIndex === -1 ? '' : line.slice(colonIndex + 1)
    if (value.startsWith(' ')) {
      value = value.slice(1)
    }

    if (field === 'event') {
      this.eventName = value
    } else if (field === 'data') {
      this.dataLines.push(value)
    }
  }

  private dispatch(): void {
    if (this.dataLines.length === 0) {
      this.eventName = ''
      return
    }
    const event: SseEvent = {
      event: this.eventName || 'message',
      data: this.dataLines.join('\n'),
    }
    this.eventName = ''
    this.dataLines = []
    this.onEvent(event)
  }
}

export interface TimerEventStreamOptions {
  onTimer: (snapshot: TimerSnapshot) => void
  onSessionCompleted: (sessionId: string) => void
  onSessionChanged?: (sessionId: string) => void
  onRunFinished?: (event: RunFinishedEvent) => void
  onConnected?: () => void
  fetchStream?: (signal: AbortSignal) => Promise<Response>
  baseDelayMs?: number
  maxDelayMs?: number
  healthyConnectionMs?: number
  random?: () => number
}

const DEFAULT_BASE_DELAY_MS = 1_000
const DEFAULT_MAX_DELAY_MS = 30_000
const DEFAULT_HEALTHY_CONNECTION_MS = 15_000

function computeBackoffDelayMs(
  attempt: number,
  baseDelayMs: number,
  maxDelayMs: number,
  random: () => number,
): number {
  const exponential = Math.min(maxDelayMs, baseDelayMs * 2 ** attempt)
  const jittered = exponential * (0.5 + random() * 0.5)
  return Math.max(100, Math.min(maxDelayMs, Math.round(jittered)))
}

export function startTimerEventStream(options: TimerEventStreamOptions): { stop: () => void } {
  const {
    onTimer,
    onSessionCompleted,
    onSessionChanged,
    onRunFinished,
    onConnected,
    fetchStream = (signal) =>
      fetchWithAuth(
        '/events',
        {
          method: 'GET',
          headers: { Accept: 'text/event-stream' },
          signal,
        },
        { refreshIfStale: true },
      ),
    baseDelayMs = DEFAULT_BASE_DELAY_MS,
    maxDelayMs = DEFAULT_MAX_DELAY_MS,
    healthyConnectionMs = DEFAULT_HEALTHY_CONNECTION_MS,
    random = Math.random,
  } = options

  let stopped = false
  let attempt = 0
  let controller: AbortController | null = null
  let reconnectTimer: ReturnType<typeof setTimeout> | null = null
  let healthyTimer: ReturnType<typeof setTimeout> | null = null

  function clearReconnectTimer() {
    if (reconnectTimer !== null) {
      clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
  }

  function clearHealthyTimer() {
    if (healthyTimer !== null) {
      clearTimeout(healthyTimer)
      healthyTimer = null
    }
  }

  function scheduleReconnect() {
    if (stopped) return
    clearReconnectTimer()
    const delay = computeBackoffDelayMs(attempt, baseDelayMs, maxDelayMs, random)
    attempt += 1
    reconnectTimer = setTimeout(() => {
      reconnectTimer = null
      if (!stopped) {
        void connect()
      }
    }, delay)
  }

  function handleSseEvent(event: SseEvent) {
    if (stopped) return
    if (event.event === 'timer') {
      try {
        const snapshot = JSON.parse(event.data) as TimerSnapshot
        if (snapshot && typeof snapshot.version === 'number') {
          onTimer(snapshot)
        }
      } catch {
        // Ignore malformed event payloads.
      }
      return
    }

    if (event.event === 'session-completed') {
      try {
        const payload = JSON.parse(event.data) as { sessionId?: unknown }
        if (typeof payload?.sessionId === 'string' && payload.sessionId) {
          onSessionCompleted(payload.sessionId)
        }
      } catch {
        // Ignore malformed event payloads.
      }
      return
    }

    if (event.event === 'session-changed') {
      try {
        const payload = JSON.parse(event.data) as { sessionId?: unknown }
        if (typeof payload?.sessionId === 'string' && payload.sessionId) {
          onSessionChanged?.(payload.sessionId)
        }
      } catch {
        // Ignore malformed event payloads.
      }
      return
    }

    if (event.event === 'run-finished') {
      try {
        const payload = JSON.parse(event.data) as Partial<RunFinishedEvent>
        if (
          typeof payload?.runId === 'string'
          && typeof payload.name === 'string'
          && typeof payload.status === 'string'
          && typeof payload.durationSeconds === 'number'
        ) {
          onRunFinished?.({
            runId: payload.runId,
            name: payload.name,
            status: payload.status,
            durationSeconds: payload.durationSeconds,
            metrics: payload.metrics && typeof payload.metrics === 'object' ? payload.metrics : {},
          })
        }
      } catch {
        // Ignore malformed event payloads.
      }
    }
  }

  async function connect() {
    if (stopped) return

    controller = new AbortController()
    const { signal } = controller

    try {
      const response = await fetchStream(signal)
      if (stopped || signal.aborted) return

      if (response.status === 401) {
        // Auth refresh failed and session ended; stop reconnecting.
        stopped = true
        return
      }

      if (!response.ok || !response.body) {
        scheduleReconnect()
        return
      }

      onConnected?.()
      const reader = response.body.getReader()
      const decoder = new TextDecoder()
      const parser = new SseParser(handleSseEvent)

      clearHealthyTimer()
      healthyTimer = setTimeout(() => {
        healthyTimer = null
        if (!stopped && !signal.aborted) {
          attempt = 0
        }
      }, healthyConnectionMs)

      try {
        while (!stopped && !signal.aborted) {
          const { done, value } = await reader.read()
          if (done) break
          if (value) {
            parser.feed(decoder.decode(value, { stream: true }))
          }
        }
        const tail = decoder.decode()
        if (tail) parser.feed(tail)
      } finally {
        clearHealthyTimer()
        try {
          await reader.cancel()
        } catch {
          // Ignore cancel failures on closed readers.
        }
      }

      if (!stopped && !signal.aborted) {
        scheduleReconnect()
      }
    } catch {
      clearHealthyTimer()
      if (!stopped && !signal.aborted) {
        scheduleReconnect()
      }
    }
  }

  void connect()

  return {
    stop() {
      if (stopped) return
      stopped = true
      clearReconnectTimer()
      clearHealthyTimer()
      controller?.abort()
      controller = null
    },
  }
}
