import { afterEach, describe, expect, test, vi } from 'vitest'
import { defaultSettings, makeTimerSnapshot } from '../test/fixtures'
import { recordServerTimeSample, resetClockOffset } from './clock'
import {
  buildTrayStatePayload,
  isExpiredRunningSnapshot,
  mapShortcutToCommand,
  mapTrayActionToCommand,
} from './nativeActions'

afterEach(() => {
  resetClockOffset()
  vi.useRealTimers()
})

describe('mapTrayActionToCommand', () => {
  test('maps start-focus while IDLE to START FOCUS with user focus duration', () => {
    const idle = makeTimerSnapshot({ status: 'IDLE', phase: 'FOCUS' })
    expect(mapTrayActionToCommand('start-focus', idle, { focusMinutes: 50 })).toEqual({
      type: 'START',
      phase: 'FOCUS',
      durationSeconds: 3000,
    })
    expect(mapTrayActionToCommand('start-focus', makeTimerSnapshot({ status: 'RUNNING' }), defaultSettings)).toBeNull()
  })

  test('maps pause while RUNNING and resume while PAUSED', () => {
    const running = makeTimerSnapshot({ status: 'RUNNING', phase: 'FOCUS' })
    const paused = makeTimerSnapshot({ status: 'PAUSED', phase: 'FOCUS', pausedRemainingSeconds: 600 })

    expect(mapTrayActionToCommand('pause', running, defaultSettings)).toEqual({ type: 'PAUSE' })
    expect(mapTrayActionToCommand('pause', paused, defaultSettings)).toBeNull()
    expect(mapTrayActionToCommand('resume', paused, defaultSettings)).toEqual({ type: 'RESUME' })
    expect(mapTrayActionToCommand('resume', running, defaultSettings)).toBeNull()
  })

  test('maps skip-break only while a break is active and binds session/version', () => {
    const shortBreak = makeTimerSnapshot({
      version: 7,
      status: 'RUNNING',
      phase: 'SHORT_BREAK',
      sessionId: 'break-session-1',
    })
    const longBreakPaused = makeTimerSnapshot({
      version: 8,
      status: 'PAUSED',
      phase: 'LONG_BREAK',
      sessionId: 'break-session-2',
    })
    const focusRunning = makeTimerSnapshot({
      version: 9,
      status: 'RUNNING',
      phase: 'FOCUS',
      sessionId: 'focus-session-1',
    })

    expect(mapTrayActionToCommand('skip-break', shortBreak, defaultSettings)).toEqual({
      type: 'DISCARD',
      expectedSessionId: 'break-session-1',
      expectedVersion: 7,
    })
    expect(mapTrayActionToCommand('skip-break', longBreakPaused, defaultSettings)).toEqual({
      type: 'DISCARD',
      expectedSessionId: 'break-session-2',
      expectedVersion: 8,
    })
    expect(mapTrayActionToCommand('skip-break', focusRunning, defaultSettings)).toBeNull()
  })

  test('maps toggle shortcut across IDLE, RUNNING and PAUSED', () => {
    expect(
      mapShortcutToCommand('toggle', makeTimerSnapshot({ status: 'IDLE' }), { focusMinutes: 25 }),
    ).toEqual({ type: 'START', phase: 'FOCUS', durationSeconds: 1500 })
    expect(
      mapShortcutToCommand('toggle', makeTimerSnapshot({ status: 'RUNNING' }), defaultSettings),
    ).toEqual({ type: 'PAUSE' })
    expect(
      mapShortcutToCommand('toggle', makeTimerSnapshot({ status: 'PAUSED' }), defaultSettings),
    ).toEqual({ type: 'RESUME' })
    expect(
      mapShortcutToCommand('capture', makeTimerSnapshot({ status: 'IDLE' }), defaultSettings),
    ).toBeNull()
  })

  test('treats a RUNNING snapshot with remaining time <= 0 as ended for tray actions and toggle shortcut', () => {
    const nowMs = Date.parse('2026-12-15T12:25:00.000Z')
    const expiredFocus = makeTimerSnapshot({
      version: 4,
      status: 'RUNNING',
      phase: 'FOCUS',
      sessionId: 'sess-expired',
      endsAt: '2026-12-15T12:25:00.000Z',
    })
    const expiredBreak = makeTimerSnapshot({
      version: 5,
      status: 'RUNNING',
      phase: 'SHORT_BREAK',
      sessionId: 'break-expired',
      endsAt: '2026-12-15T12:20:00.000Z',
    })
    const activeFocus = makeTimerSnapshot({
      version: 6,
      status: 'RUNNING',
      phase: 'FOCUS',
      sessionId: 'sess-active',
      endsAt: '2026-12-15T12:30:00.000Z',
    })

    expect(isExpiredRunningSnapshot(expiredFocus, nowMs)).toBe(true)
    expect(isExpiredRunningSnapshot(expiredBreak, nowMs)).toBe(true)
    expect(isExpiredRunningSnapshot(activeFocus, nowMs)).toBe(false)
    expect(isExpiredRunningSnapshot(makeTimerSnapshot({ status: 'IDLE' }), nowMs)).toBe(false)

    expect(mapTrayActionToCommand('start-focus', expiredFocus, { focusMinutes: 30 }, nowMs)).toEqual({
      type: 'START',
      phase: 'FOCUS',
      durationSeconds: 1800,
    })
    expect(mapTrayActionToCommand('pause', expiredFocus, defaultSettings, nowMs)).toBeNull()
    expect(mapTrayActionToCommand('skip-break', expiredBreak, defaultSettings, nowMs)).toBeNull()
    expect(mapShortcutToCommand('toggle', expiredFocus, { focusMinutes: 30 }, nowMs)).toEqual({
      type: 'START',
      phase: 'FOCUS',
      durationSeconds: 1800,
    })
  })
})

describe('buildTrayStatePayload', () => {
  test('converts server endsAt using server clock offset for RUNNING snapshots and includes sessionId', () => {
    vi.useFakeTimers()
    const localNow = Date.parse('2026-12-15T10:01:00.000Z')
    vi.setSystemTime(localNow)
    // Server clock is 60s behind local wall clock.
    recordServerTimeSample('2026-12-15T10:00:00.000Z')

    const snapshot = makeTimerSnapshot({
      status: 'RUNNING',
      phase: 'FOCUS',
      sessionId: 'sess-running-1',
      endsAt: '2026-12-15T10:25:00.000Z',
      segmentStartedAt: '2026-12-15T10:00:00.000Z',
    })
    const payload = buildTrayStatePayload(snapshot, 'Tez bölüm 2')

    expect(payload).toEqual({
      status: 'RUNNING',
      phase: 'FOCUS',
      mode: 'TIMED',
      sessionId: 'sess-running-1',
      // 25 minutes from localNow (10:01 + 25m = 10:26).
      endsAtEpochMs: Date.parse('2026-12-15T10:26:00.000Z'),
      // Segment started at server 10:00 -> local 10:01.
      segmentStartedAtEpochMs: Date.parse('2026-12-15T10:01:00.000Z'),
      focusedBeforeMs: null,
      pausedRemainingMs: null,
      focusMinutes: null,
      taskTitle: 'Tez bölüm 2',
    })
  })

  test('uses pausedRemainingMillis when PAUSED and clears fields when IDLE', () => {
    const paused = makeTimerSnapshot({
      status: 'PAUSED',
      phase: 'SHORT_BREAK',
      sessionId: 'sess-paused-1',
      pausedRemainingMillis: 123_456,
      pausedRemainingSeconds: 124,
    })
    expect(buildTrayStatePayload(paused, null)).toEqual({
      status: 'PAUSED',
      phase: 'SHORT_BREAK',
      mode: 'TIMED',
      sessionId: 'sess-paused-1',
      endsAtEpochMs: null,
      segmentStartedAtEpochMs: null,
      focusedBeforeMs: null,
      pausedRemainingMs: 123_456,
      focusMinutes: null,
      taskTitle: null,
    })

    const idle = makeTimerSnapshot({ status: 'IDLE', phase: 'FOCUS', sessionId: 'stale-sess' })
    expect(buildTrayStatePayload(idle, 'Stale task')).toEqual({
      status: 'IDLE',
      phase: 'FOCUS',
      mode: 'TIMED',
      sessionId: null,
      endsAtEpochMs: null,
      segmentStartedAtEpochMs: null,
      focusedBeforeMs: null,
      pausedRemainingMs: null,
      focusMinutes: null,
      taskTitle: null,
    })
  })

  test('includes mode, focusedBeforeMs from closed segments, and focusMinutes for FLOW sessions', () => {
    vi.useFakeTimers()
    vi.setSystemTime(Date.parse('2026-12-15T10:30:00.000Z'))
    recordServerTimeSample('2026-12-15T10:30:00.000Z')

    const runningFlow = makeTimerSnapshot({
      status: 'RUNNING',
      phase: 'FOCUS',
      mode: 'FLOW',
      sessionId: 'sess-flow-1',
      endsAt: '2026-12-15T13:00:00.000Z',
      segmentStartedAt: '2026-12-15T10:20:00.000Z',
      segments: [
        {
          taskId: null,
          startedAt: '2026-12-15T10:00:00.000Z',
          endedAt: '2026-12-15T10:15:00.000Z',
        },
      ],
    })

    expect(buildTrayStatePayload(runningFlow, 'Akış görevi', 30)).toEqual({
      status: 'RUNNING',
      phase: 'FOCUS',
      mode: 'FLOW',
      sessionId: 'sess-flow-1',
      endsAtEpochMs: Date.parse('2026-12-15T13:00:00.000Z'),
      segmentStartedAtEpochMs: Date.parse('2026-12-15T10:20:00.000Z'),
      focusedBeforeMs: 15 * 60 * 1000,
      pausedRemainingMs: null,
      focusMinutes: 30,
      taskTitle: 'Akış görevi',
    })

    const pausedFlow = makeTimerSnapshot({
      status: 'PAUSED',
      phase: 'FOCUS',
      mode: 'FLOW',
      sessionId: 'sess-flow-1',
      pausedRemainingMillis: 9_000_000,
      pausedRemainingSeconds: 9_000,
      segments: [
        {
          taskId: null,
          startedAt: '2026-12-15T10:00:00.000Z',
          endedAt: '2026-12-15T10:30:00.000Z',
        },
      ],
    })

    expect(buildTrayStatePayload(pausedFlow, 'Akış görevi', 30)).toEqual({
      status: 'PAUSED',
      phase: 'FOCUS',
      mode: 'FLOW',
      sessionId: 'sess-flow-1',
      endsAtEpochMs: null,
      segmentStartedAtEpochMs: null,
      focusedBeforeMs: 30 * 60 * 1000,
      pausedRemainingMs: 9_000_000,
      focusMinutes: 30,
      taskTitle: 'Akış görevi',
    })
  })
})
