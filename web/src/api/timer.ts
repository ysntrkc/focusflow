import { ApiError, apiRequest } from './client'

import type { components } from './types'

type Schemas = components['schemas']

export type TimerSnapshot = Schemas['TimerSnapshot']
export type TimerPhase = TimerSnapshot['phase']
export type TimerStatus = TimerSnapshot['status']
export type TimerMode = TimerSnapshot['mode']
export type TimerCommand = Schemas['TimerCommand']
export type TimerCommandType = TimerCommand['type']
export type TimerConflictProblem = Schemas['TimerConflictProblem']
export type LiveState = Schemas['LiveState']
export type OfflineSession = Schemas['OfflineSession']
export type OfflineSyncRequest = Schemas['OfflineSyncRequest']
export type OfflineSyncResponse = Schemas['OfflineSyncResponse']
export type OfflineSyncResult = OfflineSyncResponse['result']
export type SessionResponse = Schemas['SessionResponse']
export type SessionOutcome = SessionResponse['outcome']
export type SessionSource = SessionResponse['source']
export type SegmentResponse = Schemas['SegmentResponse']
export type CreateSessionRequest = Schemas['CreateSessionRequest']
export type UpdateSessionRequest = Schemas['UpdateSessionRequest']
export type ExcludeSessionRequest = Schemas['ExcludeSessionRequest']
export type ResolveSessionRequest = Schemas['ResolveSessionRequest']
export type ResolveSessionAction = ResolveSessionRequest['action']

export interface ListSessionsParams {
  from: string
  to: string
}

export function getTimer(signal?: AbortSignal) {
  return apiRequest<TimerSnapshot>('/timer', { signal })
}

export function applyTimerCommand(body: TimerCommand, signal?: AbortSignal) {
  return apiRequest<TimerSnapshot>('/timer/commands', {
    method: 'POST',
    body,
    signal,
  })
}

export function recordPresence(signal?: AbortSignal) {
  return apiRequest<void>('/timer/presence', {
    method: 'POST',
    signal,
  })
}

export function syncOfflineTimer(body: OfflineSyncRequest, signal?: AbortSignal) {
  return apiRequest<OfflineSyncResponse>('/timer/offline-sync', {
    method: 'POST',
    body,
    signal,
  })
}

export function listSessions(params: ListSessionsParams, signal?: AbortSignal) {
  const search = new URLSearchParams({
    from: params.from,
    to: params.to,
  })
  return apiRequest<SessionResponse[]>(`/sessions?${search.toString()}`, { signal })
}

export function getSession(id: string, signal?: AbortSignal) {
  return apiRequest<SessionResponse>(`/sessions/${encodeURIComponent(id)}`, { signal })
}

export function createSession(body: CreateSessionRequest, signal?: AbortSignal) {
  return apiRequest<SessionResponse>('/sessions', {
    method: 'POST',
    body,
    signal,
  })
}

export function updateSession(id: string, version: number, body: UpdateSessionRequest) {
  return apiRequest<SessionResponse>(`/sessions/${encodeURIComponent(id)}`, {
    method: 'PATCH',
    headers: { 'If-Match': String(version) },
    body,
  })
}

export function trimSession(id: string, version: number) {
  return apiRequest<void>(`/sessions/${encodeURIComponent(id)}/trim`, {
    method: 'POST',
    headers: { 'If-Match': String(version) },
  })
}

export function excludeSession(id: string, version: number, body: ExcludeSessionRequest) {
  return apiRequest<void>(`/sessions/${encodeURIComponent(id)}/exclude`, {
    method: 'POST',
    headers: { 'If-Match': String(version) },
    body,
  })
}

export function resolveSession(id: string, version: number, body: ResolveSessionRequest) {
  return apiRequest<void>(`/sessions/${encodeURIComponent(id)}/resolve`, {
    method: 'POST',
    headers: { 'If-Match': String(version) },
    body,
  })
}

export function deleteSession(id: string, version: number) {
  return apiRequest<void>(`/sessions/${encodeURIComponent(id)}`, {
    method: 'DELETE',
    headers: { 'If-Match': String(version) },
  })
}

function isTimerSnapshot(value: unknown): value is TimerSnapshot {
  if (!value || typeof value !== 'object') return false
  const candidate = value as Record<string, unknown>
  return (
    typeof candidate.version === 'number'
    && typeof candidate.status === 'string'
    && typeof candidate.phase === 'string'
    && typeof candidate.serverTime === 'string'
  )
}

export function getConflictSnapshot(error: unknown): TimerSnapshot | null {
  if (!(error instanceof ApiError) || error.status !== 409) return null
  const problem = error.problem as Partial<TimerConflictProblem>
  return isTimerSnapshot(problem.snapshot) ? problem.snapshot : null
}
