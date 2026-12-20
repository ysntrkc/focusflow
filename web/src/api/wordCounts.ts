import { apiRequest } from './client'
import type { components } from './types'
import { t } from '../i18n'

type Schemas = components['schemas']

export type WordCountPoint = Schemas['WordCountResponse']
export type WordCountChange = Schemas['WordCountChange']
export type ProjectWordCounts = Schemas['ProjectWordCountsResponse']
export type WeekProjectWords = Schemas['ProjectWords']

export function listProjectWordCounts(
  projectId: string,
  from: string,
  to: string,
  signal?: AbortSignal,
) {
  const search = new URLSearchParams({ from, to })
  return apiRequest<ProjectWordCounts>(
    `/projects/${encodeURIComponent(projectId)}/word-counts?${search.toString()}`,
    { signal },
  )
}

export function formatWordCount(value: number): string {
  const abs = Math.abs(Math.trunc(value))
  const digits = String(abs)
  const parts: string[] = []
  const rem = digits.length % 3
  for (let i = 0; i < digits.length; i += 1) {
    if (i > 0 && (i - rem) % 3 === 0) parts.push(' ')
    parts.push(digits.charAt(i))
  }
  return value < 0 ? `-${parts.join('')}` : parts.join('')
}

export function formatWordDelta(delta: number, fromFirst: boolean): string {
  const sign = delta >= 0 ? '+' : '-'
  const count = Math.abs(delta)
  const base = t('common.words', { sign, n: formatWordCount(count), count })
  return fromFirst ? t('common.sinceFirst', { base }) : base
}

export function computeSubPeriodWordChange(
  data: ProjectWordCounts,
  periodStartIso: string,
): WordCountChange | null {
  const startMs = Date.parse(periodStartIso)
  if (Number.isNaN(startMs)) return null
  const inPeriod = data.points.filter((point) => Date.parse(point.countedAt) >= startMs)
  const firstPoint = inPeriod[0]
  const latestPoint = inPeriod.at(-1)
  if (!firstPoint || !latestPoint) return null
  const beforeInWindow = data.points.filter((point) => Date.parse(point.countedAt) < startMs)
  const baselinePoint = beforeInWindow.at(-1) ?? data.baselineBeforeFrom ?? null
  const latest = latestPoint.words
  if (baselinePoint) {
    return {
      latest,
      baseline: baselinePoint.words,
      delta: latest - baselinePoint.words,
      fromFirst: false,
    }
  }
  const first = firstPoint.words
  return {
    latest,
    baseline: first,
    delta: latest - first,
    fromFirst: true,
  }
}
