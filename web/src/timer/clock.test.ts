import { afterEach, expect, test, vi } from 'vitest'
import { makeTimerSnapshot } from '../test/fixtures'
import {
  computeRemainingSeconds,
  getClockOffsetMs,
  markClockResyncPending,
  monotonicNowMs,
  recordServerTimeSample,
  resetClockOffset,
  serverNow,
} from './clock'

afterEach(() => {
  resetClockOffset()
  vi.useRealTimers()
})

test('computes RUNNING remaining time from endsAt and skewed serverTime offset using fake timers', () => {
  vi.useFakeTimers()
  // Client clock is 10 seconds behind server clock.
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const snapshot = makeTimerSnapshot({
    status: 'RUNNING',
    phase: 'FOCUS',
    serverTime: '2026-12-15T10:00:10.000Z',
    endsAt: '2026-12-15T10:15:10.000Z', // Exactly 15:00 remaining in server time.
  })

  recordServerTimeSample(snapshot.serverTime)
  expect(serverNow()).toBe(Date.parse('2026-12-15T10:00:10.000Z'))
  expect(getClockOffsetMs()).toBe(Date.parse(snapshot.serverTime) - monotonicNowMs())
  expect(computeRemainingSeconds(snapshot)).toBe(900)

  vi.advanceTimersByTime(65_000)
  expect(computeRemainingSeconds(snapshot)).toBe(835)

  vi.advanceTimersByTime(900_000)
  expect(computeRemainingSeconds(snapshot)).toBe(0)
})

test('ignores wall-clock jumps because server time is anchored to performance.now() (#8)', () => {
  vi.useFakeTimers()
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const snapshot = makeTimerSnapshot({
    status: 'RUNNING',
    phase: 'FOCUS',
    serverTime: '2026-12-15T10:00:00.000Z',
    endsAt: '2026-12-15T10:15:00.000Z', // 15:00 remaining
  })

  recordServerTimeSample(snapshot.serverTime)
  expect(computeRemainingSeconds(snapshot)).toBe(900)

  // Move device wall clock forward 10 minutes without advancing monotonic time.
  vi.setSystemTime(new Date('2026-12-15T10:10:00.000Z'))
  expect(computeRemainingSeconds(snapshot)).toBe(900)

  // Advancing monotonic time by 10 seconds reduces remaining time by 10 seconds.
  vi.advanceTimersByTime(10_000)
  expect(computeRemainingSeconds(snapshot)).toBe(890)
})

test('resynchronizes immediately on a fresh sample after markClockResyncPending without median lag (#8)', () => {
  const base = Date.parse('2026-12-15T10:00:00.000Z')
  // Fill all 5 median slots with offset = 0.
  for (let i = 0; i < 5; i += 1) {
    recordServerTimeSample(new Date(base + i * 1_000).toISOString(), base + i * 1_000)
  }
  expect(getClockOffsetMs()).toBe(0)

  // Simulate device wake: monotonic clock stayed at base + 5_000 while server advanced +120_000ms.
  markClockResyncPending()
  recordServerTimeSample(new Date(base + 125_000).toISOString(), base + 5_000)
  expect(getClockOffsetMs()).toBe(120_000)
})

test('uses median of recent clock offset samples to resist outliers', () => {
  const base = Date.parse('2026-12-15T10:00:00.000Z')
  recordServerTimeSample(new Date(base + 5_000).toISOString(), base)
  recordServerTimeSample(new Date(base + 5_100).toISOString(), base)
  recordServerTimeSample(new Date(base + 90_000).toISOString(), base) // outlier
  recordServerTimeSample(new Date(base + 4_900).toISOString(), base)
  recordServerTimeSample(new Date(base + 5_050).toISOString(), base)

  expect(getClockOffsetMs()).toBe(5_050)
})

test('returns pausedRemainingSeconds directly when PAUSED regardless of endsAt or wall clock', () => {
  vi.useFakeTimers()
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const snapshot = makeTimerSnapshot({
    status: 'PAUSED',
    phase: 'FOCUS',
    pausedRemainingSeconds: 742,
    endsAt: null,
    serverTime: '2026-12-15T10:00:00.000Z',
  })

  expect(computeRemainingSeconds(snapshot)).toBe(742)
  vi.advanceTimersByTime(120_000)
  expect(computeRemainingSeconds(snapshot)).toBe(742)
})

test('returns whole milliseconds even when performance.now() is fractional', () => {
  // A paused remainder derived from fractional instants was rejected by the server (more than
  // three decimals), so every local instant must be a whole millisecond.
  recordServerTimeSample('2026-12-15T10:00:00.000Z', 1000.25)
  const now = serverNow(61_234.678)
  expect(Number.isInteger(now)).toBe(true)
  expect(now).toBe(Date.parse('2026-12-15T10:01:00.234Z'))
})
