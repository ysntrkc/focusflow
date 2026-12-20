import { apiRequest } from './client'
import type { components } from './types'

type Schemas = components['schemas']

export type Milestone = Schemas['MilestoneResponse']
export type MilestoneForecast = Schemas['MilestoneForecast']
export type ForecastStatus = MilestoneForecast['status']
export type ForecastBasis = MilestoneForecast['basis']
export type PaceSource = MilestoneForecast['paceSource']
export type CreateMilestoneRequest = Schemas['CreateMilestoneRequest']
export type UpdateMilestoneRequest = Schemas['UpdateMilestoneRequest']
export type MilestoneState = 'open' | 'all'

export interface MilestoneListParams {
  projectId?: string | null
  state?: MilestoneState
}

export function listMilestones(params: MilestoneListParams = {}, signal?: AbortSignal) {
  const search = new URLSearchParams()
  if (params.projectId) {
    search.set('projectId', params.projectId)
  }
  if (params.state) {
    search.set('state', params.state)
  }
  const query = search.toString()
  return apiRequest<Milestone[]>(query ? `/milestones?${query}` : '/milestones', { signal })
}

export function createMilestone(body: CreateMilestoneRequest) {
  return apiRequest<Milestone>('/milestones', { method: 'POST', body })
}

export function updateMilestone(id: string, version: number, body: UpdateMilestoneRequest) {
  return apiRequest<Milestone>(`/milestones/${encodeURIComponent(id)}`, {
    method: 'PATCH',
    headers: { 'If-Match': String(version) },
    body,
  })
}

export function deleteMilestone(id: string, version: number) {
  return apiRequest<void>(`/milestones/${encodeURIComponent(id)}`, {
    method: 'DELETE',
    headers: { 'If-Match': String(version) },
  })
}
