import { formatWeeklyHoursNumber } from '../lib/date'

export function ThinProgressBar({ value, max }: { value: number; max: number }) {
  const percent = max > 0 ? Math.min(100, Math.max(0, (value / max) * 100)) : 0
  return (
    <div aria-hidden="true" className="h-1.5 w-full overflow-hidden rounded-full bg-line">
      <div className="h-full rounded-full bg-dab" style={{ width: `${percent}%` }} />
    </div>
  )
}

export function WeeklyGoalBar({ focusedSeconds, goalSeconds, label = 'Bu hafta' }: {
  focusedSeconds: number
  goalSeconds: number
  label?: string
}) {
  const goalHours = goalSeconds / 3600
  const focusedHours = Math.max(0, focusedSeconds) / 3600
  const goalLabel = `${formatWeeklyHoursNumber(goalSeconds)} sa`
  const goalReached = focusedSeconds < 3600
    ? `${Math.floor(Math.max(0, focusedSeconds) / 60)} dk`
    : formatWeeklyHoursNumber(focusedSeconds)
  const progressText = `${goalReached} / ${goalLabel}`

  return (
    <div className="space-y-2">
      <div className="flex items-baseline justify-between gap-3 text-[0.875rem]">
        <span className="text-ink-soft">{label}</span>
        <span className="duration-num font-semibold text-ink">{progressText}</span>
      </div>
      <div
        role="progressbar"
        aria-label="Haftalık odak hedefi"
        aria-valuemin={0}
        aria-valuemax={goalHours}
        aria-valuenow={Math.min(goalHours, Math.round(focusedHours * 10) / 10)}
        aria-valuetext={progressText}
      >
        <ThinProgressBar value={focusedSeconds} max={goalSeconds} />
      </div>
    </div>
  )
}
