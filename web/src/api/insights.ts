import { apiRequest } from './client'
import type { components } from './types'

type Schemas = components['schemas']

export type InsightsResponse = Schemas['InsightsResponse']
export type HeatmapCell = Schemas['HeatmapCell']
export type WeekBucket = Schemas['WeekBucket']
export type ProjectSeries = Schemas['ProjectSeries']
export type EstimateAccuracy = Schemas['EstimateAccuracy']

export function getInsights(weeks: number, signal?: AbortSignal) {
  const search = new URLSearchParams({ weeks: String(weeks) })
  return apiRequest<InsightsResponse>(`/insights?${search.toString()}`, { signal })
}
