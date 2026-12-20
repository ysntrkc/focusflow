import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, test, vi } from 'vitest'
import type { MiniStatePayload } from '../native/types'
import { MiniTimer } from './MiniTimer'

type EventCallback = (event: { payload: unknown }) => void

const mockState = vi.hoisted(() => ({
  callOrder: [] as string[],
  invoke: vi.fn<(cmd: string, args?: Record<string, unknown>) => Promise<unknown>>(),
  listen: vi.fn<(eventName: string, handler: EventCallback) => Promise<() => void>>(),
  listeners: new Map<string, Set<EventCallback>>(),
}))

function emitMiniEvent(payload: unknown) {
  const callbacks = mockState.listeners.get('mini-state')
  if (!callbacks) return
  for (const cb of callbacks) {
    cb({ payload })
  }
}

vi.mock('@tauri-apps/api/core', () => ({
  invoke: (cmd: string, args?: Record<string, unknown>) => {
    mockState.callOrder.push(`invoke:${cmd}`)
    return mockState.invoke(cmd, args)
  },
}))

vi.mock('@tauri-apps/api/event', () => ({
  listen: (eventName: string, handler: EventCallback) => {
    mockState.callOrder.push(`listen:${eventName}`)
    return mockState.listen(eventName, handler)
  },
}))

function makeMiniState(overrides: Partial<MiniStatePayload> = {}): MiniStatePayload {
  return {
    status: 'IDLE',
    phase: 'FOCUS',
    mode: 'TIMED',
    sessionId: null,
    endsAtEpochMs: null,
    segmentStartedAtEpochMs: null,
    focusedBeforeMs: 0,
    pausedRemainingMs: null,
    focusMinutes: 25,
    taskTitle: null,
    display: 'Hazır',
    revision: 0,
    ...overrides,
  }
}

beforeEach(() => {
  mockState.callOrder = []
  mockState.listeners.clear()
  mockState.invoke.mockReset().mockResolvedValue(undefined)
  mockState.listen.mockReset().mockImplementation((eventName, handler) => {
    let set = mockState.listeners.get(eventName)
    if (!set) {
      set = new Set()
      mockState.listeners.set(eventName, set)
    }
    set.add(handler)
    return Promise.resolve(() => {
      mockState.listeners.get(eventName)?.delete(handler)
    })
  })
})

describe('MiniTimer', () => {
  test('listens to mini-state before calling mini_snapshot and keeps the higher revision', async () => {
    let resolveSnapshot!: (value: MiniStatePayload) => void
    const snapshotPromise = new Promise<MiniStatePayload>((resolve) => {
      resolveSnapshot = resolve
    })

    mockState.invoke.mockImplementation((cmd) => {
      if (cmd === 'mini_snapshot') return snapshotPromise
      return Promise.resolve(undefined)
    })

    render(<MiniTimer />)

    await waitFor(() => {
      expect(mockState.callOrder).toEqual(['listen:mini-state', 'invoke:mini_snapshot'])
    })

    // A newer event arrives before mini_snapshot resolves.
    act(() => {
      emitMiniEvent(
        makeMiniState({
          status: 'RUNNING',
          phase: 'FOCUS',
          sessionId: 'sess-1',
          taskTitle: 'Tez literatür taraması',
          display: '24:13',
          revision: 5,
        }),
      )
    })

    expect(await screen.findByText('24:13')).toBeVisible()
    expect(screen.getByText('Tez literatür taraması')).toBeVisible()
    expect(screen.getByRole('button', { name: 'Duraklat' })).toBeVisible()

    // Older snapshot resolves after the event and must be ignored.
    act(() => {
      resolveSnapshot(
        makeMiniState({
          status: 'IDLE',
          display: 'Hazır',
          revision: 3,
        }),
      )
    })

    await new Promise((resolve) => setTimeout(resolve, 10))
    expect(screen.getByText('24:13')).toBeVisible()
    expect(screen.getByRole('button', { name: 'Duraklat' })).toBeVisible()

    // Even newer event updates the view to PAUSED.
    act(() => {
      emitMiniEvent(
        makeMiniState({
          status: 'PAUSED',
          phase: 'FOCUS',
          sessionId: 'sess-1',
          taskTitle: 'Tez literatür taraması',
          display: '‖ 24:10',
          revision: 6,
        }),
      )
    })

    expect(await screen.findByText('‖ 24:10')).toBeVisible()
    expect(screen.getByRole('button', { name: 'Devam et' })).toBeVisible()

    // Stale event with lower revision is ignored.
    act(() => {
      emitMiniEvent(
        makeMiniState({
          status: 'RUNNING',
          display: '24:12',
          revision: 4,
        }),
      )
    })
    expect(screen.getByText('‖ 24:10')).toBeVisible()
  })

  test('renders idle state and dispatches mini_action, mini_open_main, and mini_close', async () => {
    mockState.invoke.mockImplementation((cmd) => {
      if (cmd === 'mini_snapshot') {
        return Promise.resolve(makeMiniState({ status: 'IDLE', display: 'Hazır', revision: 1 }))
      }
      return Promise.resolve(undefined)
    })

    const visitor = userEvent.setup()
    const { container } = render(<MiniTimer />)

    expect(await screen.findByText('Hazır')).toBeVisible()
    expect(container.querySelector('[data-tauri-drag-region]')).not.toBeNull()

    await visitor.click(screen.getByRole('button', { name: 'Odaklan' }))
    expect(mockState.invoke).toHaveBeenCalledWith('mini_action', { action: 'start-focus' })

    await visitor.click(screen.getByRole('button', { name: 'Aç' }))
    expect(mockState.invoke).toHaveBeenCalledWith('mini_open_main', undefined)

    await visitor.click(screen.getByRole('button', { name: 'Kapat' }))
    expect(mockState.invoke).toHaveBeenCalledWith('mini_close', undefined)

    // Switch to running -> pause, paused -> resume.
    act(() => {
      emitMiniEvent(
        makeMiniState({
          status: 'RUNNING',
          phase: 'SHORT_BREAK',
          display: '04:55',
          revision: 2,
        }),
      )
    })
    await visitor.click(await screen.findByRole('button', { name: 'Duraklat' }))
    expect(mockState.invoke).toHaveBeenCalledWith('mini_action', { action: 'pause' })

    act(() => {
      emitMiniEvent(
        makeMiniState({
          status: 'PAUSED',
          phase: 'SHORT_BREAK',
          display: '‖ 04:55',
          revision: 3,
        }),
      )
    })
    await visitor.click(await screen.findByRole('button', { name: 'Devam et' }))
    expect(mockState.invoke).toHaveBeenCalledWith('mini_action', { action: 'resume' })
  })
})
