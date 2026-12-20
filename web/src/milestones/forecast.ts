import type { Milestone, MilestoneForecast } from '../api/milestones'
import type { Task } from '../api/phase1'
import type { Week } from '../api/week'
import { formatFocusedSeconds } from '../lib/date'

export function formatTaskProgress(focusedSeconds: number, estimateMinutes: number | null): string {
  const focused = formatFocusedSeconds(focusedSeconds)
  if (estimateMinutes === null) return focused
  const estimate = formatFocusedSeconds(estimateMinutes * 60)
  return `${focused || '0 dk'} / ${estimate}`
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
  const formattedRatio = ratio.toFixed(1).replace('.', ',')
  let detail: string
  if (percentDiff === 0) {
    detail = 'tam tuttu'
  } else if (percentDiff > 0) {
    detail = `%${percentDiff} uzun sürdü`
  } else {
    detail = `%${Math.abs(percentDiff)} kısa sürdü`
  }
  return `Tahmin isabeti: ${formattedRatio} (${detail})`
}

export function formatForecastAmount(seconds: number): string {
  const abs = Math.max(0, Math.abs(seconds))
  if (abs < 3600) {
    const minutes = Math.max(1, Math.round(abs / 60))
    return `${minutes} dk`
  }
  const hours = Math.round(abs / 3600)
  return `${hours} sa`
}

export function formatDaysLeft(daysLeft: number): string {
  if (daysLeft === 0) return 'bugün'
  if (daysLeft > 0) return `${daysLeft} gün kaldı`
  return `${Math.abs(daysLeft)} gün gecikti`
}

export function formatForecastState(forecast: MilestoneForecast): string {
  let base: string
  switch (forecast.status) {
    case 'OVERDUE':
      base = `${formatForecastAmount(forecast.remainingSeconds ?? 0)} iş kaldı`
      break
    case 'BEHIND':
      base = `${formatForecastAmount(Math.abs(forecast.gapSeconds ?? 0))} geride`
      break
    case 'AHEAD':
      base = `${formatForecastAmount(forecast.gapSeconds ?? 0)} önde`
      break
    case 'ON_TRACK':
      base = 'yolunda'
      break
    case 'OVER_ESTIMATE':
      base = 'tahmin aşıldı'
      break
    case 'NO_ESTIMATE':
      base = 'tahmin yok'
      break
    case 'COMPLETE':
      base = 'bitti mi?'
      break
    case 'DONE':
      base = 'tamamlandı'
      break
  }
  return forecast.partial ? `${base} · tahmin eksik` : base
}

export function formatMilestoneStatusLine(forecast: MilestoneForecast): string {
  if (forecast.status === 'DONE') return 'Tamamlandı'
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
