import { describe, expect, test } from 'vitest'
import { makeMilestone, makeMilestoneForecast, makeTask } from '../test/fixtures'
import {
  formatTaskProgress,
  formatTodayMilestoneLine,
  formatWeekEstimateAccuracy,
  selectFirstReadyTask,
  selectTodayMilestone,
} from './forecast'

describe('formatTaskProgress', () => {
  test('formats focused against estimate when estimate exists', () => {
    expect(formatTaskProgress(4800, 180)).toBe('1 sa 20 dk / 3 sa')
    expect(formatTaskProgress(0, 180)).toBe('0 dk / 3 sa')
    expect(formatTaskProgress(1500, null)).toBe('25 dk')
    expect(formatTaskProgress(30, null)).toBe('')
  })
})

describe('formatWeekEstimateAccuracy', () => {
  test('computes weighted ratio and ignores off-timer or unestimated tasks', () => {
    expect(
      formatWeekEstimateAccuracy([
        { id: '1', title: 'A', completedAt: '2026-12-16T10:00:00Z', estimateMinutes: 60, focusedSeconds: 2100 },
        { id: '2', title: 'B', completedAt: '2026-12-16T11:00:00Z', estimateMinutes: 40, focusedSeconds: 6300 },
        { id: '3', title: 'Off-timer', completedAt: '2026-12-16T12:00:00Z', estimateMinutes: 120, focusedSeconds: 0 },
        { id: '4', title: 'No est', completedAt: '2026-12-16T13:00:00Z', estimateMinutes: null, focusedSeconds: 3600 },
      ]),
    ).toBe('Tahmin isabeti: 1,4 (%40 uzun sürdü)')

    expect(
      formatWeekEstimateAccuracy([
        { id: '1', title: 'Fast', completedAt: '2026-12-16T10:00:00Z', estimateMinutes: 100, focusedSeconds: 4800 },
      ]),
    ).toBe('Tahmin isabeti: 0,8 (%20 kısa sürdü)')

    expect(
      formatWeekEstimateAccuracy([
        { id: '1', title: 'Exact', completedAt: '2026-12-16T10:00:00Z', estimateMinutes: 60, focusedSeconds: 3600 },
      ]),
    ).toBe('Tahmin isabeti: 1,0 (tam tuttu)')

    expect(formatWeekEstimateAccuracy([])).toBeNull()
  })
})

describe('formatTodayMilestoneLine', () => {
  test('renders Turkish copy for every forecast status and partial flag', () => {
    const cases: [Parameters<typeof makeMilestoneForecast>[0], string][] = [
      [{ status: 'OVERDUE', daysLeft: -3, remainingSeconds: 6 * 3600 }, 'Bölüm 3 — 3 gün gecikti, 6 sa iş kaldı'],
      [{ status: 'BEHIND', daysLeft: 12, gapSeconds: -6 * 3600 }, 'Bölüm 3 — 12 gün kaldı, 6 sa geride'],
      [{ status: 'BEHIND', daysLeft: 2, gapSeconds: -40 * 60 }, 'Bölüm 3 — 2 gün kaldı, 40 dk geride'],
      [{ status: 'AHEAD', daysLeft: 10, gapSeconds: 4 * 3600 }, 'Bölüm 3 — 10 gün kaldı, 4 sa önde'],
      [{ status: 'ON_TRACK', daysLeft: 0 }, 'Bölüm 3 — bugün, yolunda'],
      [{ status: 'OVER_ESTIMATE', daysLeft: 4 }, 'Bölüm 3 — 4 gün kaldı, tahmin aşıldı'],
      [{ status: 'NO_ESTIMATE', daysLeft: 5, basis: null }, 'Bölüm 3 — 5 gün kaldı, tahmin yok'],
      [{ status: 'COMPLETE', daysLeft: 2 }, 'Bölüm 3 — 2 gün kaldı, bitti mi?'],
      [{ status: 'BEHIND', daysLeft: 7, gapSeconds: -3 * 3600, partial: true }, 'Bölüm 3 — 7 gün kaldı, 3 sa geride · tahmin eksik'],
    ]
    for (const [overrides, expected] of cases) {
      const milestone = makeMilestone({ title: 'Bölüm 3', forecast: makeMilestoneForecast(overrides) })
      expect(formatTodayMilestoneLine(milestone)).toBe(expected)
    }
  })
})

describe('selectTodayMilestone', () => {
  test('prefers planned projects, falls back to all projects, and counts later late candidates', () => {
    const p1 = '01940000-0000-7000-8000-000000000001'
    const p2 = '01940000-0000-7000-8000-000000000002'
    const nearOnTrack = makeMilestone({
      id: 'm1',
      projectId: p1,
      dueOn: '2026-12-20',
      forecast: makeMilestoneForecast({ status: 'ON_TRACK' }),
    })
    const laterBehind = makeMilestone({
      id: 'm2',
      projectId: p1,
      dueOn: '2026-12-25',
      forecast: makeMilestoneForecast({ status: 'BEHIND', gapSeconds: -7200 }),
    })
    const otherOverdue = makeMilestone({
      id: 'm3',
      projectId: p2,
      dueOn: '2026-12-14',
      forecast: makeMilestoneForecast({ status: 'OVERDUE', daysLeft: -2, remainingSeconds: 3600 }),
    })

    // With plan containing p1 task: restricts to p1 milestones, counts m2 as +1 geride
    const plannedSelection = selectTodayMilestone(
      [nearOnTrack, laterBehind, otherOverdue],
      [makeTask({ projectId: p1 })],
    )
    expect(plannedSelection?.milestone.id).toBe('m1')
    expect(plannedSelection?.lateOthersCount).toBe(1)

    // With empty plan: all unarchived milestones considered; m3 (overdue) comes first, m2 is +1 geride
    const emptyPlanSelection = selectTodayMilestone([nearOnTrack, laterBehind, otherOverdue], [])
    expect(emptyPlanSelection?.milestone.id).toBe('m3')
    expect(emptyPlanSelection?.lateOthersCount).toBe(1)

    // When planned project has no milestones: falls back to all unarchived milestones
    const fallbackSelection = selectTodayMilestone(
      [nearOnTrack],
      [makeTask({ projectId: '01940000-0000-7000-8000-000000000099' })],
    )
    expect(fallbackSelection?.milestone.id).toBe('m1')
  })
})

describe('selectFirstReadyTask', () => {
  test('selects DOING before TODO, then dueOn nulls last, createdAt, id; ignores INBOX and WAITING', () => {
    const m = 'm1'
    const inbox = makeTask({ id: 't1', milestoneId: m, status: 'INBOX', dueOn: '2026-12-10' })
    const waiting = makeTask({ id: 't2', milestoneId: m, status: 'WAITING', dueOn: '2026-12-10' })
    const todoEarlyDue = makeTask({ id: 't3', milestoneId: m, status: 'TODO', dueOn: '2026-12-18' })
    const todoNoDue = makeTask({ id: 't4', milestoneId: m, status: 'TODO', dueOn: null })
    const doingNoDue = makeTask({ id: 't5', milestoneId: m, status: 'DOING', dueOn: null })
    const doingDue = makeTask({ id: 't6', milestoneId: m, status: 'DOING', dueOn: '2026-12-22' })

    expect(selectFirstReadyTask(m, [inbox, waiting])?.id).toBeUndefined()
    expect(selectFirstReadyTask(m, [inbox, waiting, todoNoDue, todoEarlyDue])?.id).toBe('t3')
    expect(selectFirstReadyTask(m, [todoEarlyDue, doingNoDue, doingDue])?.id).toBe('t6')
    expect(selectFirstReadyTask(m, [todoEarlyDue, doingNoDue])?.id).toBe('t5')
  })
})
