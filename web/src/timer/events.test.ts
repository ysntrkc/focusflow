import { afterEach, expect, test, vi } from 'vitest'
import type { TimerSnapshot } from '../api/timer'
import { makeTimerSnapshot } from '../test/fixtures'
import { SseParser, startTimerEventStream, type SseEvent } from './events'

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
})

test('parses multi-event SSE chunks split arbitrarily across reads and ignores heartbeat comments', () => {
  const received: SseEvent[] = []
  const parser = new SseParser((event) => received.push(event))

  const snap1 = makeTimerSnapshot({ version: 2, status: 'RUNNING' })
  const fullPayload = [
    ':heartbeat\n\n',
    `event: timer\ndata: ${JSON.stringify(snap1)}\n\n`,
    'event: session-completed\r\ndata: {"sessionId":"sess-42"}\r\n\r\n',
  ].join('')

  // Split into awkward small chunks across field names, JSON strings, and blank lines.
  const cut1 = 15
  const cut2 = 48
  const cut3 = fullPayload.length - 18
  parser.feed(fullPayload.slice(0, cut1))
  parser.feed(fullPayload.slice(cut1, cut2))
  parser.feed(fullPayload.slice(cut2, cut3))
  parser.feed(fullPayload.slice(cut3))

  expect(received).toHaveLength(2)
  expect(received[0]).toEqual({ event: 'timer', data: JSON.stringify(snap1) })
  expect(received[1]).toEqual({ event: 'session-completed', data: '{"sessionId":"sess-42"}' })
})

test('preserves named SSE events when CRLF is split across chunk boundaries (#10)', () => {
  const received: SseEvent[] = []
  const parser = new SseParser((event) => received.push(event))

  const snap = makeTimerSnapshot({ version: 7, status: 'RUNNING' })
  // Split right between \r and \n after the event line, and again on the blank terminator.
  parser.feed('event: timer\r')
  parser.feed(`\ndata: ${JSON.stringify(snap)}\r\n\r`)
  parser.feed('\n')
  parser.feed('event: session-completed\r')
  parser.feed('')
  parser.feed('\ndata: {"sessionId":"sess-99"}\r\n\r\n')

  expect(received).toEqual([
    { event: 'timer', data: JSON.stringify(snap) },
    { event: 'session-completed', data: '{"sessionId":"sess-99"}' },
  ])
})

test('keeps exponential reconnect backoff across short-lived connections that emit an initial snapshot and resets only after a sustained healthy connection (#9)', async () => {
  vi.useFakeTimers()

  const encoder = new TextEncoder()
  const snap = makeTimerSnapshot({ version: 1, status: 'IDLE' })
  let connectionCount = 0
  const fourthControllerRef: { current: ReadableStreamDefaultController<Uint8Array> | null } = {
    current: null,
  }

  const fetchStream = vi.fn(() => {
    connectionCount += 1
    const idx = connectionCount
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(encoder.encode(`event: timer\ndata: ${JSON.stringify(snap)}\n\n`))
        if (idx < 4) {
          // Evict immediately right after initial snapshot (simulates server 5-stream limit).
          controller.close()
        } else {
          fourthControllerRef.current = controller
        }
      },
    })
    return Promise.resolve(new Response(stream, {
      status: 200,
      headers: { 'Content-Type': 'text/event-stream' },
    }))
  })

  const handle = startTimerEventStream({
    fetchStream,
    onTimer: () => {},
    onSessionCompleted: () => {},
    baseDelayMs: 1_000,
    maxDelayMs: 30_000,
    healthyConnectionMs: 15_000,
    random: () => 1,
  })

  try {
    await vi.waitFor(() => {
      expect(fetchStream).toHaveBeenCalledTimes(1)
    })

    // First drop: attempt 0 -> 1_000ms delay.
    await vi.advanceTimersByTimeAsync(1_000)
    await vi.waitFor(() => {
      expect(fetchStream).toHaveBeenCalledTimes(2)
    })

    // Second drop: attempt 1 -> 2_000ms delay (must NOT reconnect at 1_000ms).
    await vi.advanceTimersByTimeAsync(1_000)
    expect(fetchStream).toHaveBeenCalledTimes(2)
    await vi.advanceTimersByTimeAsync(1_000)
    await vi.waitFor(() => {
      expect(fetchStream).toHaveBeenCalledTimes(3)
    })

    // Third drop: attempt 2 -> 4_000ms delay (must NOT reconnect at 2_000ms).
    await vi.advanceTimersByTimeAsync(2_000)
    expect(fetchStream).toHaveBeenCalledTimes(3)
    await vi.advanceTimersByTimeAsync(2_000)
    await vi.waitFor(() => {
      expect(fetchStream).toHaveBeenCalledTimes(4)
    })

    // Fourth connection stays healthy for 15_000ms, resetting backoff to attempt 0.
    await vi.advanceTimersByTimeAsync(15_000)
    fourthControllerRef.current?.close()

    await vi.advanceTimersByTimeAsync(1_000)
    await vi.waitFor(() => {
      expect(fetchStream).toHaveBeenCalledTimes(5)
    })
  } finally {
    handle.stop()
  }
})

test('streams split chunks from fetch body, reconnects after drop, and delivers new snapshot', async () => {
  vi.useFakeTimers()

  const encoder = new TextEncoder()
  const snap1 = makeTimerSnapshot({ version: 3, status: 'RUNNING' })
  const snap2 = makeTimerSnapshot({ version: 4, status: 'PAUSED', pausedRemainingSeconds: 600 })
  const receivedSnapshots: TimerSnapshot[] = []
  const completedIds: string[] = []

  let connectionCount = 0
  const fetchStream = vi.fn(() => {
    connectionCount += 1
    if (connectionCount === 1) {
      const firstBlock = `event: timer\ndata: ${JSON.stringify(snap1)}\n\nevent: session-completed\ndata: {"sessionId":"s-1"}\n\n`
      const half = Math.floor(firstBlock.length / 2)
      const stream = new ReadableStream<Uint8Array>({
        start(controller) {
          controller.enqueue(encoder.encode(':heartbeat\n\n'))
          controller.enqueue(encoder.encode(firstBlock.slice(0, half)))
          controller.enqueue(encoder.encode(firstBlock.slice(half)))
          // Drop the stream (EOF) to trigger reconnect.
          controller.close()
        },
      })
      return Promise.resolve(new Response(stream, {
        status: 200,
        headers: { 'Content-Type': 'text/event-stream' },
      }))
    }

    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(encoder.encode(`event: timer\ndata: ${JSON.stringify(snap2)}\n\n`))
      },
    })
    return Promise.resolve(new Response(stream, {
      status: 200,
      headers: { 'Content-Type': 'text/event-stream' },
    }))
  })

  const handle = startTimerEventStream({
    fetchStream,
    onTimer: (snapshot) => receivedSnapshots.push(snapshot),
    onSessionCompleted: (sessionId) => completedIds.push(sessionId),
    baseDelayMs: 1_000,
    maxDelayMs: 30_000,
    random: () => 1,
  })

  try {
    await vi.waitFor(() => {
      expect(receivedSnapshots).toEqual([snap1])
      expect(completedIds).toEqual(['s-1'])
    })

    expect(fetchStream).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(1_000)

    await vi.waitFor(() => {
      expect(fetchStream).toHaveBeenCalledTimes(2)
      expect(receivedSnapshots).toEqual([snap1, snap2])
    })
  } finally {
    handle.stop()
  }
})
