import { useMemo, useState } from 'react'
import { getErrorMessage } from '../api/client'
import type { HeatmapCell, ProjectSeries, WeekBucket } from '../api/insights'
import { useInsightsQuery, useProjectsQuery } from '../api/queries'
import { formatFocusedSeconds } from '../lib/date'
import { Button } from '../ui/Button'
import { intlLocale, t } from '../i18n'

const WEEK_OPTIONS = [4, 12, 26, 52] as const
const WEEKDAY_LABELS = t('insights.weekdays').split(',')
const HOUR_TICKS = [0, 6, 12, 18, 23] as const
const FALLBACK_SERIES_COLORS = [
  '#3D3A8C',
  '#C45B4D',
  '#2D7D6E',
  '#B57B2B',
  '#6A4C93',
  '#4B778D',
] as const

function formatShortWeek(isoDate: string): string {
  const parts = isoDate.split('-')
  if (parts.length !== 3) return isoDate
  return `${parts[2]}.${parts[1]}`
}

function formatHoursAxis(seconds: number): string {
  const hours = seconds / 3600
  if (hours === 0) return t('insights.hours', { hours: 0 })
  if (hours < 10) {
    return t('insights.hours', { hours: hours.toLocaleString(intlLocale(), { maximumFractionDigits: 1 }) })
  }
  return t('insights.hours', { hours: Math.round(hours) })
}

function HeatmapSection({ cells }: { cells: readonly HeatmapCell[] }) {
  const cellMap = useMemo(() => {
    const map = new Map<string, HeatmapCell>()
    for (const cell of cells) {
      map.set(`${cell.weekday}:${cell.hour}`, cell)
    }
    return map
  }, [cells])

  const maxSeconds = useMemo(
    () => cells.reduce((max, cell) => Math.max(max, cell.focusedSeconds), 0),
    [cells],
  )

  const leftPad = 36
  const topPad = 20
  const cellSize = 18
  const gap = 3
  const step = cellSize + gap
  const width = leftPad + 24 * step + 4
  const height = topPad + 7 * step + 8

  return (
    <section aria-labelledby="insights-heatmap-heading" className="space-y-3">
      <div className="space-y-1">
        <h2 id="insights-heatmap-heading" className="text-[1.125rem] font-semibold text-ink">
          {t('insights.bestHours')}
        </h2>
      </div>

      <div className="overflow-x-auto rounded-[12px] border border-line bg-surface p-4">
        <svg
          role="img"
          aria-label={t('insights.heatmap')}
          viewBox={`0 0 ${width} ${height}`}
          className="block h-auto w-full min-w-[460px]"
        >
          {HOUR_TICKS.map((hour) => (
            <text
              key={hour}
              x={leftPad + hour * step + cellSize / 2}
              y={13}
              textAnchor="middle"
              fill="var(--color-ink-soft)"
              fontSize="10"
            >
              {String(hour).padStart(2, '0')}
            </text>
          ))}

          {WEEKDAY_LABELS.map((label, dayIdx) => {
            const weekday = dayIdx + 1
            const y = topPad + dayIdx * step
            return (
              <g key={weekday}>
                <text
                  x={leftPad - 8}
                  y={y + cellSize - 4}
                  textAnchor="end"
                  fill="var(--color-ink-soft)"
                  fontSize="10"
                >
                  {label}
                </text>
                {Array.from({ length: 24 }, (_, hour) => {
                  const cell = cellMap.get(`${weekday}:${hour}`)
                  const seconds = cell?.focusedSeconds ?? 0
                  const ratio = maxSeconds > 0 ? seconds / maxSeconds : 0
                  const opacity = seconds === 0 ? 0 : Math.min(1, 0.18 + ratio * 0.82)
                  const durationText = seconds > 0 ? formatFocusedSeconds(seconds) : t('today.zeroMinutes')
                  const ratingText = cell?.avgRating !== null && cell?.avgRating !== undefined
                    ? t('insights.cellRating', {
                      rating: cell.avgRating.toLocaleString(intlLocale(), { maximumFractionDigits: 1 }),
                    })
                    : ''
                  const x = leftPad + hour * step
                  return (
                    <g key={hour}>
                      <rect
                        x={x}
                        y={y}
                        width={cellSize}
                        height={cellSize}
                        rx={3}
                        fill="var(--color-ground)"
                        stroke="var(--color-line)"
                        strokeWidth={0.75}
                      />
                      {seconds > 0 && (
                        <rect
                          x={x}
                          y={y}
                          width={cellSize}
                          height={cellSize}
                          rx={3}
                          fill="var(--color-hema)"
                          fillOpacity={opacity}
                        />
                      )}
                      <title>
                        {`${label} ${String(hour).padStart(2, '0')}:00 — ${durationText}${ratingText}`}
                      </title>
                    </g>
                  )
                })}
              </g>
            )
          })}
        </svg>
      </div>

      <p className="text-[0.8125rem] text-ink-soft">
        {t('insights.heatmapHint')}
      </p>
    </section>
  )
}

function WeeksBarChartSection({ weeks }: { weeks: readonly WeekBucket[] }) {
  const maxSeconds = useMemo(() => {
    let peak = 3600
    for (const bucket of weeks) {
      if (bucket.focusedSeconds > peak) peak = bucket.focusedSeconds
      if (bucket.goalSeconds > peak) peak = bucket.goalSeconds
    }
    return peak
  }, [weeks])

  const goalSeconds = weeks.length > 0 ? weeks[weeks.length - 1]!.goalSeconds : 0
  const width = 620
  const height = 210
  const padLeft = 44
  const padRight = 14
  const padTop = 16
  const padBottom = 28
  const chartW = width - padLeft - padRight
  const chartH = height - padTop - padBottom
  const slotW = weeks.length > 0 ? chartW / weeks.length : chartW
  const barW = Math.max(4, Math.min(28, slotW * 0.68))
  const labelStep = weeks.length > 26 ? 6 : weeks.length > 14 ? 3 : weeks.length > 8 ? 2 : 1
  const goalY = goalSeconds > 0 ? padTop + chartH * (1 - goalSeconds / maxSeconds) : null

  return (
    <section aria-labelledby="insights-weeks-heading" className="space-y-3">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 id="insights-weeks-heading" className="text-[1.125rem] font-semibold text-ink">
          {t('insights.weeklyGoal')}
        </h2>
        {goalSeconds > 0 && (
          <span className="duration-num text-[0.8125rem] text-eosin">
            {t('insights.goal', { hours: formatHoursAxis(goalSeconds) })}
          </span>
        )}
      </div>

      <div className="overflow-x-auto rounded-[12px] border border-line bg-surface p-4">
        <svg
          role="img"
          aria-label={t('insights.weeklyChart')}
          viewBox={`0 0 ${width} ${height}`}
          className="block h-auto w-full min-w-[420px]"
        >
          <line
            x1={padLeft}
            y1={padTop + chartH}
            x2={width - padRight}
            y2={padTop + chartH}
            stroke="var(--color-line)"
            strokeWidth={1}
          />
          <text
            x={padLeft - 6}
            y={padTop + 4}
            textAnchor="end"
            fill="var(--color-ink-soft)"
            fontSize="10"
          >
            {formatHoursAxis(maxSeconds)}
          </text>
          <text
            x={padLeft - 6}
            y={padTop + chartH}
            textAnchor="end"
            fill="var(--color-ink-soft)"
            fontSize="10"
          >
            {t('insights.hours', { hours: 0 })}
          </text>

          {weeks.map((bucket, idx) => {
            const barH = maxSeconds > 0 ? (bucket.focusedSeconds / maxSeconds) * chartH : 0
            const x = padLeft + idx * slotW + (slotW - barW) / 2
            const y = padTop + chartH - barH
            const metGoal = bucket.goalSeconds > 0 && bucket.focusedSeconds >= bucket.goalSeconds
            const showLabel = idx % labelStep === 0 || idx === weeks.length - 1
            return (
              <g key={bucket.weekStart}>
                <rect
                  x={x}
                  y={y}
                  width={barW}
                  height={Math.max(barH, bucket.focusedSeconds > 0 ? 2 : 0)}
                  rx={2}
                  fill="var(--color-hema)"
                  fillOpacity={metGoal ? 0.92 : 0.45}
                >
                  <title>
                    {t('insights.weekBar', {
                      week: bucket.weekStart,
                      focused: formatFocusedSeconds(bucket.focusedSeconds) || t('today.zeroMinutes'),
                      goal: formatHoursAxis(bucket.goalSeconds),
                    })}
                  </title>
                </rect>
                {showLabel && (
                  <text
                    x={x + barW / 2}
                    y={height - 8}
                    textAnchor="middle"
                    fill="var(--color-ink-soft)"
                    fontSize="10"
                  >
                    {formatShortWeek(bucket.weekStart)}
                  </text>
                )}
              </g>
            )
          })}

          {goalY !== null && (
            <line
              x1={padLeft}
              y1={goalY}
              x2={width - padRight}
              y2={goalY}
              stroke="var(--color-eosin)"
              strokeWidth={1.5}
              strokeDasharray="4 4"
            />
          )}
        </svg>
      </div>
    </section>
  )
}

function ProjectLinesSection({
  weeks,
  series,
  projectColors,
}: {
  weeks: readonly WeekBucket[]
  series: readonly ProjectSeries[]
  projectColors: ReadonlyMap<string, string>
}) {
  const maxSeconds = useMemo(() => {
    let peak = 3600
    for (const item of series) {
      for (const sec of item.weeks) {
        if (sec > peak) peak = sec
      }
    }
    return peak
  }, [series])

  const width = 620
  const height = 210
  const padLeft = 44
  const padRight = 16
  const padTop = 16
  const padBottom = 28
  const chartW = width - padLeft - padRight
  const chartH = height - padTop - padBottom
  const pointCount = weeks.length
  const labelStep = pointCount > 26 ? 6 : pointCount > 14 ? 3 : pointCount > 8 ? 2 : 1

  const coloredSeries = useMemo(
    () =>
      series.map((item, idx) => {
        const color = item.projectId
          ? (projectColors.get(item.projectId) ?? FALLBACK_SERIES_COLORS[idx % FALLBACK_SERIES_COLORS.length]!)
          : '#6E7280'
        const totalSeconds = item.weeks.reduce((sum, sec) => sum + sec, 0)
        return { item, color, totalSeconds }
      }),
    [series, projectColors],
  )

  return (
    <section aria-labelledby="insights-projects-heading" className="space-y-3">
      <h2 id="insights-projects-heading" className="text-[1.125rem] font-semibold text-ink">
        {t('insights.byProject')}
      </h2>

      {coloredSeries.length === 0 ? (
        <p className="muted">{t('insights.byProjectEmpty')}</p>
      ) : (
        <div className="space-y-3 rounded-[12px] border border-line bg-surface p-4">
          <div className="overflow-x-auto">
            <svg
              role="img"
              aria-label={t('insights.projectChart')}
              viewBox={`0 0 ${width} ${height}`}
              className="block h-auto w-full min-w-[420px]"
            >
              <line
                x1={padLeft}
                y1={padTop + chartH}
                x2={width - padRight}
                y2={padTop + chartH}
                stroke="var(--color-line)"
                strokeWidth={1}
              />
              <text
                x={padLeft - 6}
                y={padTop + 4}
                textAnchor="end"
                fill="var(--color-ink-soft)"
                fontSize="10"
              >
                {formatHoursAxis(maxSeconds)}
              </text>
              <text
                x={padLeft - 6}
                y={padTop + chartH}
                textAnchor="end"
                fill="var(--color-ink-soft)"
                fontSize="10"
              >
                {t('insights.hours', { hours: 0 })}
              </text>

              {weeks.map((bucket, idx) => {
                const showLabel = idx % labelStep === 0 || idx === pointCount - 1
                if (!showLabel) return null
                const x = pointCount > 1
                  ? padLeft + (idx / (pointCount - 1)) * chartW
                  : padLeft + chartW / 2
                return (
                  <text
                    key={bucket.weekStart}
                    x={x}
                    y={height - 8}
                    textAnchor="middle"
                    fill="var(--color-ink-soft)"
                    fontSize="10"
                  >
                    {formatShortWeek(bucket.weekStart)}
                  </text>
                )
              })}

              {coloredSeries.map(({ item, color }) => {
                const points = item.weeks
                  .map((sec, idx) => {
                    const x = pointCount > 1
                      ? padLeft + (idx / (pointCount - 1)) * chartW
                      : padLeft + chartW / 2
                    const y = padTop + chartH * (1 - sec / maxSeconds)
                    return `${x.toFixed(1)},${y.toFixed(1)}`
                  })
                  .join(' ')

                return (
                  <g key={item.projectId ?? 'none'}>
                    <polyline
                      fill="none"
                      stroke={color}
                      strokeWidth={2}
                      strokeLinejoin="round"
                      strokeLinecap="round"
                      points={points}
                    />
                    {item.weeks.map((sec, idx) => {
                      const x = pointCount > 1
                        ? padLeft + (idx / (pointCount - 1)) * chartW
                        : padLeft + chartW / 2
                      const y = padTop + chartH * (1 - sec / maxSeconds)
                      const weekStart = weeks[idx]?.weekStart ?? ''
                      return (
                        <circle key={idx} cx={x} cy={y} r={2.5} fill={color}>
                          <title>
                            {`${item.name} · ${weekStart}: ${formatFocusedSeconds(sec) || t('today.zeroMinutes')}`}
                          </title>
                        </circle>
                      )
                    })}
                  </g>
                )
              })}
            </svg>
          </div>

          <ul className="flex flex-wrap gap-x-4 gap-y-1.5 text-[0.8125rem]">
            {coloredSeries.map(({ item, color, totalSeconds }) => (
              <li key={item.projectId ?? 'none'} className="inline-flex items-center gap-1.5">
                <span
                  aria-hidden="true"
                  className="inline-block h-2.5 w-2.5 rounded-full"
                  style={{ backgroundColor: color }}
                />
                <span className="font-medium text-ink">{item.name}</span>
                <span className="duration-num text-ink-soft">
                  {formatFocusedSeconds(totalSeconds) || t('today.zeroMinutes')}
                </span>
              </li>
            ))}
          </ul>
        </div>
      )}
    </section>
  )
}

export function InsightsPage() {
  const [weeks, setWeeks] = useState<number>(12)
  const insightsQuery = useInsightsQuery(weeks)
  const projectsQuery = useProjectsQuery()

  const projectColors = useMemo(() => {
    const map = new Map<string, string>()
    for (const project of projectsQuery.data ?? []) {
      map.set(project.id, project.color)
    }
    return map
  }, [projectsQuery.data])

  const data = insightsQuery.data
  const loadError = insightsQuery.isError
    ? getErrorMessage(insightsQuery.error, t('insights.loadFailed'))
    : null

  return (
    <div className="space-y-8">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <h1>{t('insights.title')}</h1>
        <div className="flex flex-wrap gap-1.5" role="group" aria-label={t('insights.range')}>
          {WEEK_OPTIONS.map((option) => {
            const active = weeks === option
            return (
              <button
                key={option}
                type="button"
                aria-pressed={active}
                onClick={() => setWeeks(option)}
                className={[
                  'button duration-num',
                  active ? 'border-hema bg-hema/10 text-hema' : '',
                ].join(' ')}
              >
                {t('insights.weeksOption', { count: option })}
              </button>
            )
          })}
        </div>
      </header>

      {insightsQuery.isPending && !data && (
        <p role="status" className="muted">{t('insights.loading')}</p>
      )}

      {loadError && !data && (
        <div role="alert" className="space-y-3">
          <p className="error">{loadError}</p>
          <Button onClick={() => { void insightsQuery.refetch() }}>{t('common.retry')}</Button>
        </div>
      )}

      {data && (
        <div className="space-y-8">
          <section
            aria-labelledby="insights-accuracy-heading"
            className="rounded-[12px] border border-line bg-surface p-4"
          >
            <h2 id="insights-accuracy-heading" className="text-[0.875rem] font-semibold text-ink-soft">
              {t('insights.accuracy')}
            </h2>
            {data.estimateAccuracy ? (
              <div className="mt-1 flex flex-wrap items-baseline gap-x-3 gap-y-1">
                <p className="duration-num text-[1.5rem] font-semibold text-ink">
                  {data.estimateAccuracy.ratio.toLocaleString(intlLocale(), {
                    minimumFractionDigits: 2,
                    maximumFractionDigits: 2,
                  })}×
                </p>
                <p className="text-[0.875rem] text-ink-soft">
                  {t('insights.accuracyDetail', { count: data.estimateAccuracy.tasks })}
                </p>
              </div>
            ) : (
              <p className="mt-1 text-[0.875rem] text-ink-soft">
                {t('insights.accuracyEmpty')}
              </p>
            )}
          </section>

          <HeatmapSection cells={data.heatmap} />

          <WeeksBarChartSection weeks={data.weeks} />

          <ProjectLinesSection
            weeks={data.weeks}
            series={data.byProject}
            projectColors={projectColors}
          />
        </div>
      )}
    </div>
  )
}
