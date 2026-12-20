import { apiRequest } from './client'
import type { components } from './types'

type Schemas = components['schemas']

export type Run = Schemas['RunResponse']
export type RunStatus = Run['status']
export type UpdateRunRequest = Schemas['UpdateRunRequest']

export interface ListRunsParams {
  from?: string
  to?: string
  finishedSince?: string
  status?: RunStatus
}

export function listRuns(params: ListRunsParams = {}, signal?: AbortSignal) {
  const search = new URLSearchParams()
  if (params.from) search.set('from', params.from)
  if (params.to) search.set('to', params.to)
  if (params.finishedSince) search.set('finishedSince', params.finishedSince)
  if (params.status) search.set('status', params.status)
  const query = search.toString()
  return apiRequest<Run[]>(query ? `/runs?${query}` : '/runs', { signal })
}

export function getRun(id: string, signal?: AbortSignal) {
  return apiRequest<Run>(`/runs/${encodeURIComponent(id)}`, { signal })
}

export function updateRun(id: string, version: number, body: UpdateRunRequest) {
  return apiRequest<Run>(`/runs/${encodeURIComponent(id)}`, {
    method: 'PATCH',
    headers: { 'If-Match': String(version) },
    body,
  })
}

export function deleteRun(id: string, version: number) {
  return apiRequest<void>(`/runs/${encodeURIComponent(id)}`, {
    method: 'DELETE',
    headers: { 'If-Match': String(version) },
  })
}
