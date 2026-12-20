import { afterEach, describe, expect, test, vi } from 'vitest'
import { makeRun } from '../test/fixtures'
import {
  formatRunNotification,
  getFinishedSinceParam,
  notifyRunFinishedIfUnseen,
  resetRunNotificationState,
  runToFinishedEvent,
} from './runNotifications'

afterEach(() => {
  resetRunNotificationState()
  vi.restoreAllMocks()
})

describe('runNotifications', () => {
  test('should_formatSucceededFailedAndLostNotificationsWithAtMostThreeMetrics', () => {
    const succeeded = formatRunNotification({
      runId: 'r1',
      name: 'train-model',
      status: 'SUCCEEDED',
      durationSeconds: 12 * 3600 + 4 * 60,
      metrics: { val_ssim: 0.71, psnr: 22.4, fid: 18.2, extra: 99 },
    })
    expect(succeeded.title).toBe('Deney bitti')
    expect(succeeded.body).toBe('Deney bitti: train-model, 12 sa 4 dk, val_ssim 0,71, psnr 22,4, fid 18,2')

    const failed = formatRunNotification({
      runId: 'r2',
      name: 'oom-run',
      status: 'FAILED',
      durationSeconds: 180,
      metrics: {},
    })
    expect(failed.title).toBe('Deney başarısız')
    expect(failed.body).toBe('Deney başarısız: oom-run, 3 dk')

    const lost = formatRunNotification({
      runId: 'r3',
      name: 'stale-run',
      status: 'LOST',
      durationSeconds: 3600,
      metrics: {},
    })
    expect(lost.title).toBe('Deney bağlantısı koptu')
    expect(lost.body).toBe('Deney bağlantısı koptu: stale-run, 1 sa')
  })

  test('should_dedupePerRunIdAndStatusAndCapLookbackAt24Hours', () => {
    const createdNotifications: { title: string; body?: string }[] = []
    class MockNotification {
      static permission: NotificationPermission = 'granted'
      constructor(title: string, options?: NotificationOptions) {
        createdNotifications.push({ title, body: options?.body })
      }
    }
    vi.stubGlobal('Notification', MockNotification)

    const event = {
      runId: 'run-1',
      name: 'train-model',
      status: 'SUCCEEDED' as const,
      durationSeconds: 7200,
      metrics: { val_ssim: 0.71 },
    }

    expect(notifyRunFinishedIfUnseen(event, '2026-12-15T08:00:00Z')).toBe(true)
    expect(notifyRunFinishedIfUnseen(event, '2026-12-15T08:00:00Z')).toBe(false)
    expect(createdNotifications).toHaveLength(1)

    // A different status for the same run ID notifies again (e.g. LOST -> SUCCEEDED).
    expect(
      notifyRunFinishedIfUnseen({ ...event, status: 'LOST' }, '2026-12-15T07:00:00Z'),
    ).toBe(true)
    expect(createdNotifications).toHaveLength(2)

    // Within 24h returns stored lastSeenAt; older than 24h clamps to now - 24h.
    const within24h = Date.parse('2026-12-15T20:00:00Z')
    expect(getFinishedSinceParam(within24h)).toBe('2026-12-15T08:00:00.000Z')

    const over24h = Date.parse('2026-12-18T12:00:00Z')
    expect(getFinishedSinceParam(over24h)).toBe('2026-12-17T12:00:00.000Z')
  })

  test('should_convertFinishedRunToEventWithOnlyNumericMetrics', () => {
    const run = makeRun({
      status: 'SUCCEEDED',
      startedAt: '2026-12-15T06:00:00Z',
      finishedAt: '2026-12-15T07:30:00Z',
      metrics: { val_ssim: 0.71, notes: 'ignore-me' as unknown as number, epoch: 50 },
    })
    const event = runToFinishedEvent(run)
    expect(event).toEqual({
      runId: run.id,
      name: run.name,
      status: 'SUCCEEDED',
      durationSeconds: 5400,
      metrics: { val_ssim: 0.71, epoch: 50 },
    })

    expect(runToFinishedEvent(makeRun({ status: 'RUNNING', finishedAt: null }))).toBeNull()
  })
})
