import type { Run, RunStatus } from '../api/runs'
import type { SessionResponse } from '../api/timer'
import { shiftCalendarDate, startOfDayInstantInTimeZone } from '../lib/date'
import { t } from '../i18n'

export function runStatusLabel(status: RunStatus): string {
  switch (status) {
    case 'RUNNING':
      return t('run.status.RUNNING')
    case 'SUCCEEDED':
      return t('run.status.SUCCEEDED')
    case 'FAILED':
      return t('run.status.FAILED')
    case 'LOST':
      return t('run.status.LOST')
  }
}

export function runStatusColorClass(status: RunStatus): string {
  switch (status) {
    case 'RUNNING':
      return 'bg-hema'
    case 'SUCCEEDED':
      return 'bg-dab'
    case 'FAILED':
      return 'bg-danger'
    case 'LOST':
      return 'bg-ink-soft'
  }
}

export function runStatusTextClass(status: RunStatus): string {
  switch (status) {
    case 'RUNNING':
      return 'text-hema'
    case 'SUCCEEDED':
      return 'text-dab'
    case 'FAILED':
      return 'text-danger'
    case 'LOST':
      return 'text-ink-soft'
  }
}

export function runDurationSeconds(run: Run, nowMs = Date.now()): number {
  const startMs = Date.parse(run.startedAt)
  if (Number.isNaN(startMs)) return 0
  const endMs = run.finishedAt ? Date.parse(run.finishedAt) : nowMs
  if (Number.isNaN(endMs)) return 0
  return Math.max(0, Math.floor((endMs - startMs) / 1000))
}

interface BarSpan {
  id: string
  leftPct: number
  widthPct: number
  title: string
  colorClass: string
}

function computeSpan(
  startIso: string,
  endMs: number,
  dayStartMs: number,
  dayDurationMs: number,
): { leftPct: number; widthPct: number } | null {
  const startMs = Date.parse(startIso)
  if (Number.isNaN(startMs) || Number.isNaN(endMs) || dayDurationMs <= 0) return null
  const clampedStart = Math.max(dayStartMs, Math.min(dayStartMs + dayDurationMs, startMs))
  const clampedEnd = Math.max(clampedStart, Math.min(dayStartMs + dayDurationMs, endMs))
  const leftPct = ((clampedStart - dayStartMs) / dayDurationMs) * 100
  const widthPct = Math.max(1.2, ((clampedEnd - clampedStart) / dayDurationMs) * 100)
  return { leftPct, widthPct: Math.min(100 - leftPct, widthPct) }
}

export function DayTimelineBar({
  day,
  timeZone,
  sessions,
  runs,
  nowMs,
}: {
  day: string
  timeZone: string
  sessions: SessionResponse[]
  runs: Run[]
  nowMs: number
}) {
  if (runs.length === 0) return null

  const dayStartMs = startOfDayInstantInTimeZone(day, timeZone).getTime()
  const dayEndMs = startOfDayInstantInTimeZone(shiftCalendarDate(day, 1), timeZone).getTime()
  const dayDurationMs = Math.max(1, dayEndMs - dayStartMs)

  const sessionBars: BarSpan[] = []
  for (const session of sessions) {
    const span = computeSpan(session.startedAt, Date.parse(session.endedAt), dayStartMs, dayDurationMs)
    if (!span) continue
    sessionBars.push({
      id: session.id,
      leftPct: span.leftPct,
      widthPct: span.widthPct,
      title: t('run.focusSession'),
      colorClass: session.overlaps ? 'bg-ink-soft/50' : 'bg-dab',
    })
  }

  const runBars: BarSpan[] = []
  for (const run of runs) {
    const endMs = run.finishedAt ? Date.parse(run.finishedAt) : nowMs
    const span = computeSpan(run.startedAt, endMs, dayStartMs, dayDurationMs)
    if (!span) continue
    runBars.push({
      id: run.id,
      leftPct: span.leftPct,
      widthPct: span.widthPct,
      title: `${run.name} (${runStatusLabel(run.status)})`,
      colorClass: runStatusColorClass(run.status),
    })
  }

  return (
    <div
      aria-label={t('run.timeline')}
      className="space-y-1.5 rounded-[8px] border border-line bg-surface px-3 py-2"
    >
      {sessionBars.length > 0 && (
        <div className="relative h-2.5 w-full rounded-full bg-line/40">
          {sessionBars.map((bar) => (
            <span
              key={bar.id}
              title={bar.title}
              style={{ left: `${bar.leftPct}%`, width: `${bar.widthPct}%` }}
              className={`absolute inset-y-0 rounded-full ${bar.colorClass}`}
            />
          ))}
        </div>
      )}
      <div className="relative h-1.5 w-full rounded-full bg-line/40">
        {runBars.map((bar) => (
          <span
            key={bar.id}
            title={bar.title}
            style={{ left: `${bar.leftPct}%`, width: `${bar.widthPct}%` }}
            className={`absolute inset-y-0 rounded-full ${bar.colorClass}`}
          />
        ))}
      </div>
      <div className="flex justify-between text-[0.6875rem] text-ink-soft duration-num">
        <span>00:00</span>
        <span>12:00</span>
        <span>24:00</span>
      </div>
    </div>
  )
}
