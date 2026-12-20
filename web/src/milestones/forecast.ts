import type { Milestone, MilestoneForecast } from '../api/milestones'
import type { Task } from '../api/phase1'
import type { Week } from '../api/week'
import { formatFocusedSeconds } from '../lib/date'
import { intlLocale, t } from '../i18n'

export function formatTaskProgress(focusedSeconds: number, estimateMinutes: number | null): string {
  const focused = formatFocusedSeconds(focusedSeconds)
  if (estimateMinutes === null) return focused
  const estimate = formatFocusedSeconds(estimateMinutes * 60)
  return `${focused || t('today.zeroMinutes')} / ${estimate}`
}

export function formatWeekEstimateAccuracy(doneTasks: Week['tasksDone']): string | null {
  let totalFocused = 0
  let totalEstimate = 0
  for (const task of doneTasks) {
    const estimate = task.estimateMinutes ?? null
    const focused = task.focusedSeconds ?? 0
    if (estimate !== null && estimate > 0 && focused > 0) {
      totalFocused += focused
      totalEstimate += estimate * 60
    }
  }
  if (totalEstimate === 0) return null
  const ratio = totalFocused / totalEstimate
  const percentDiff = Math.round((ratio - 1) * 100)
  const formattedRatio = new Intl.NumberFormat(intlLocale(), {
    minimumFractionDigits: 1,
    maximumFractionDigits: 1,
  }).format(ratio)
  let detail: string
  if (percentDiff === 0) {
    detail = t('forecast.exact')
  } else if (percentDiff > 0) {
    detail = t('forecast.longer', { percent: percentDiff })
  } else {
    detail = t('forecast.shorter', { percent: Math.abs(percentDiff) })
  }
  return t('forecast.accuracy', { ratio: formattedRatio, detail })
}

export function formatForecastAmount(seconds: number): string {
  const abs = Math.max(0, Math.abs(seconds))
  if (abs < 3600) {
    const minutes = Math.max(1, Math.round(abs / 60))
    return t('common.minutesShort', { minutes })
  }
  const hours = Math.round(abs / 3600)
  return t('common.hoursShort', { hours })
}

export function formatDaysLeft(daysLeft: number): string {
  if (daysLeft === 0) return t('forecast.today')
  if (daysLeft > 0) return t('forecast.daysLeft', { count: daysLeft })
  return t('forecast.daysLate', { count: Math.abs(daysLeft) })
}

export function formatForecastState(forecast: MilestoneForecast): string {
  let base: string
  switch (forecast.status) {
    case 'OVERDUE':
      base = t('forecast.remaining', { amount: formatForecastAmount(forecast.remainingSeconds ?? 0) })
      break
    case 'BEHIND':
      base = t('forecast.behind', { amount: formatForecastAmount(Math.abs(forecast.gapSeconds ?? 0)) })
      break
    case 'AHEAD':
      base = t('forecast.ahead', { amount: formatForecastAmount(forecast.gapSeconds ?? 0) })
      break
    case 'ON_TRACK':
      base = t('forecast.onTrack')
      break
    case 'OVER_ESTIMATE':
      base = t('forecast.overEstimate')
      break
    case 'NO_ESTIMATE':
      base = t('forecast.noEstimate')
      break
    case 'COMPLETE':
      base = t('forecast.complete')
      break
    case 'DONE':
      base = t('forecast.done')
      break
  }
  return forecast.partial ? t('forecast.partial', { base }) : base
}

export function formatMilestoneStatusLine(forecast: MilestoneForecast): string {
  if (forecast.status === 'DONE') return t('forecast.doneStatus')
  return `${formatDaysLeft(forecast.daysLeft)}, ${formatForecastState(forecast)}`
}

export function formatTodayMilestoneLine(milestone: Milestone): string {
  return `${milestone.title} — ${formatMilestoneStatusLine(milestone.forecast)}`
}

export interface TodayMilestoneSelection {
  milestone: Milestone
  lateOthersCount: number
}

export function selectTodayMilestone(
  milestones: readonly Milestone[],
  plannedTasks: readonly Task[],
): TodayMilestoneSelection | null {
  const open = milestones.filter((m) => m.doneAt === null)
  if (open.length === 0) return null

  const plannedProjectIds = new Set(
    plannedTasks.map((task) => task.projectId).filter((id): id is string => Boolean(id)),
  )
  const matching = plannedProjectIds.size > 0
    ? open.filter((m) => plannedProjectIds.has(m.projectId))
    : []
  const candidates = (matching.length > 0 ? matching : open)
    .slice()
    .sort((a, b) => a.dueOn.localeCompare(b.dueOn) || a.id.localeCompare(b.id))

  const [milestone, ...rest] = candidates
  if (!milestone) return null
  const lateOthersCount = rest.filter(
    (m) => m.forecast.status === 'BEHIND' || m.forecast.status === 'OVERDUE',
  ).length

  return { milestone, lateOthersCount }
}

export function selectFirstReadyTask(milestoneId: string, tasks: readonly Task[]): Task | null {
  const ready = tasks
    .filter((task) => task.milestoneId === milestoneId && (task.status === 'DOING' || task.status === 'TODO'))
    .sort((a, b) => {
      const statusRank = (task: Task) => (task.status === 'DOING' ? 0 : 1)
      const byStatus = statusRank(a) - statusRank(b)
      if (byStatus !== 0) return byStatus
      if (a.dueOn !== b.dueOn) {
        if (a.dueOn === null) return 1
        if (b.dueOn === null) return -1
        const byDue = a.dueOn.localeCompare(b.dueOn)
        if (byDue !== 0) return byDue
      }
      const byCreated = a.createdAt.localeCompare(b.createdAt)
      if (byCreated !== 0) return byCreated
      return a.id.localeCompare(b.id)
    })
  return ready[0] ?? null
}
