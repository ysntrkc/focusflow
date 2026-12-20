import { apiRequest } from './client'
import type { components } from './types'

export type Week = components['schemas']['WeekResponse']

export function getWeek(weekStart: string, signal?: AbortSignal) {
  return apiRequest<Week>(`/weeks/${encodeURIComponent(weekStart)}`, { signal })
}
