import { useMemo } from 'react'
import { getErrorMessage } from '../api/client'
import type { Project } from '../api/phase1'
import { useProjectWordCountsQuery, useTodayDate } from '../api/queries'
import {
  computeSubPeriodWordChange,
  formatWordCount,
  formatWordDelta,
} from '../api/wordCounts'
import {
  dateKeyInTimeZone,
  formatShortCalendarDate,
  shiftCalendarDate,
  startOfDayInstantInTimeZone,
} from '../lib/date'
import { Button } from '../ui/Button'
import { t } from '../i18n'

export interface ProjectWordCountsSectionProps {
  project: Project
}

const CHART_WIDTH = 360
const CHART_HEIGHT = 72
const PAD_X = 6
const PAD_Y = 8

export function ProjectWordCountsSection({ project }: ProjectWordCountsSectionProps) {
  const { date: todayDate, timeZone, isReady } = useTodayDate()

  const range = useMemo(() => {
    if (!isReady || !todayDate || !timeZone) {
      return { from: '', to: '', todayStart: '' }
    }
    const fromDate = shiftCalendarDate(todayDate, -29)
    const toDateExclusive = shiftCalendarDate(todayDate, 1)
    return {
      from: startOfDayInstantInTimeZone(fromDate, timeZone).toISOString(),
      to: startOfDayInstantInTimeZone(toDateExclusive, timeZone).toISOString(),
      todayStart: startOfDayInstantInTimeZone(todayDate, timeZone).toISOString(),
    }
  }, [isReady, todayDate, timeZone])

  const query = useProjectWordCountsQuery(project.id, range.from, range.to, isReady)

  if (query.isError) {
    return (
      <section aria-label={t('words.title')} className="space-y-2 border-b border-line pb-4">
        <p role="alert" className="error">
          {getErrorMessage(query.error, t('words.loadFailed'))}
        </p>
        <Button onClick={() => { void query.refetch() }}>{t('common.retry')}</Button>
      </section>
    )
  }

  const data = query.data
  if (!data || data.points.length === 0) {
    return null
  }

  const latestPoint = data.points[data.points.length - 1]!
  const todayChange = range.todayStart ? computeSubPeriodWordChange(data, range.todayStart) : null
  const periodChange = data.change

  const wordsValues = data.points.map((point) => point.words)
  const minWords = Math.min(...wordsValues)
  const maxWords = Math.max(...wordsValues)
  const span = Math.max(1, maxWords - minWords)

  const times = data.points.map((point) => Date.parse(point.countedAt))
  const minTime = times[0]!
  const maxTime = times[times.length - 1]!
  const timeSpan = Math.max(1, maxTime - minTime)

  const coords = data.points.map((point, index) => {
    const x =
      data.points.length === 1
        ? CHART_WIDTH / 2
        : PAD_X + ((times[index]! - minTime) / timeSpan) * (CHART_WIDTH - PAD_X * 2)
    const y =
      maxWords === minWords
        ? CHART_HEIGHT / 2
        : PAD_Y + (1 - (point.words - minWords) / span) * (CHART_HEIGHT - PAD_Y * 2)
    return { x, y, point }
  })

  const polylinePoints = coords.map((c) => `${c.x.toFixed(1)},${c.y.toFixed(1)}`).join(' ')
  const firstDateLabel = formatShortCalendarDate(dateKeyInTimeZone(data.points[0]!.countedAt, timeZone ?? undefined))
  const latestDateLabel = formatShortCalendarDate(dateKeyInTimeZone(latestPoint.countedAt, timeZone ?? undefined))

  return (
    <section aria-label={t('words.title')} className="space-y-3 border-b border-line pb-4">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 className="text-[1rem] font-semibold text-ink">{t('words.title')}</h2>
        <span className="duration-num text-[0.9375rem] font-semibold text-ink">
          {t('words.count', { n: formatWordCount(latestPoint.words), count: latestPoint.words })}
        </span>
      </div>

      <div className="flex flex-wrap items-baseline gap-x-4 gap-y-1 text-[0.875rem]">
        {todayChange && todayChange.delta !== undefined ? (
          <span className="duration-num text-dab">
            {t('words.today', { delta: formatWordDelta(todayChange.delta, Boolean(todayChange.fromFirst)) })}
          </span>
        ) : (
          <span className="muted">{t('words.noneToday')}</span>
        )}
        {periodChange && periodChange.delta !== undefined && (
          <span className="duration-num text-ink-soft">
            {t('words.last30', { delta: formatWordDelta(periodChange.delta, Boolean(periodChange.fromFirst)) })}
          </span>
        )}
      </div>

      <div className="space-y-1">
        <svg
          viewBox={`0 0 ${CHART_WIDTH} ${CHART_HEIGHT}`}
          role="img"
          aria-label={t('words.chart', {
            project: project.name,
            words: t('words.count', { n: formatWordCount(latestPoint.words), count: latestPoint.words }),
          })}
          className="h-18 w-full overflow-visible text-hema"
          preserveAspectRatio="none"
        >
          {coords.length > 1 && (
            <polyline
              fill="none"
              stroke="currentColor"
              strokeWidth="2"
              strokeLinejoin="round"
              strokeLinecap="round"
              points={polylinePoints}
            />
          )}
          {coords.map((c) => (
            <circle
              key={c.point.id}
              cx={c.x}
              cy={c.y}
              r="2.5"
              fill="currentColor"
            />
          ))}
        </svg>
        <div className="flex items-center justify-between text-[0.75rem] text-ink-soft">
          <span>{firstDateLabel}</span>
          <span className="duration-num">
            {formatWordCount(minWords)} – {formatWordCount(maxWords)}
          </span>
          <span>{latestDateLabel}</span>
        </div>
      </div>
    </section>
  )
}
