import { apiRequest } from './client'

import type { components } from './types'

type Schemas = components['schemas']

export type Project = Schemas['ProjectResponse']
export type CreateProjectRequest = Schemas['CreateProjectRequest']
export type UpdateProjectRequest = Schemas['UpdateProjectRequest']
export type Task = Schemas['TaskResponse']
export type TaskStatus = Task['status']
export type ChecklistItem = Schemas['ChecklistItem']
export type CreateTaskRequest = Schemas['CreateTaskRequest']
export type UpdateTaskRequest = Schemas['UpdateTaskRequest']
export type Tag = Schemas['TagResponse']
export type CreateTagRequest = Schemas['CreateTagRequest']
export type UpdateTagRequest = Schemas['UpdateTagRequest']
export type DayPlan = Schemas['DayPlanResponse']
export type PutDayPlanRequest = Schemas['ReplaceDayPlanRequest']
export type UserSettings = Schemas['SettingsResponse']

export const defaultUserSettings: UserSettings = {
  focusMinutes: 25,
  shortBreakMinutes: 5,
  longBreakMinutes: 15,
  longBreakEvery: 4,
  weeklyGoalHours: 10,
  timeZone: 'Europe/Istanbul',
}

export interface TaskListParams {
  statuses?: TaskStatus[]
  since?: string
}

export function listProjects(signal?: AbortSignal) {
  return apiRequest<Project[]>('/projects', { signal })
}

export function createProject(body: CreateProjectRequest) {
  return apiRequest<Project>('/projects', { method: 'POST', body })
}

export function updateProject(id: string, version: number, body: UpdateProjectRequest) {
  return apiRequest<Project>(`/projects/${encodeURIComponent(id)}`, {
    method: 'PATCH',
    headers: { 'If-Match': String(version) },
    body,
  })
}

export function deleteProject(id: string, version: number) {
  return apiRequest<void>(`/projects/${encodeURIComponent(id)}`, {
    method: 'DELETE',
    headers: { 'If-Match': String(version) },
  })
}

export function listTags(signal?: AbortSignal) {
  return apiRequest<Tag[]>('/tags', { signal })
}

export function createTag(body: CreateTagRequest) {
  return apiRequest<Tag>('/tags', { method: 'POST', body })
}

export function updateTag(id: string, version: number, body: UpdateTagRequest) {
  return apiRequest<Tag>(`/tags/${encodeURIComponent(id)}`, {
    method: 'PATCH',
    headers: { 'If-Match': String(version) },
    body,
  })
}

export function deleteTag(id: string, version: number) {
  return apiRequest<void>(`/tags/${encodeURIComponent(id)}`, {
    method: 'DELETE',
    headers: { 'If-Match': String(version) },
  })
}

export function listTasks(params: TaskListParams = {}, signal?: AbortSignal) {
  const search = new URLSearchParams()
  if (params.statuses) {
    for (const status of params.statuses) {
      search.append('status', status)
    }
  }
  if (params.since) {
    search.set('since', params.since)
  }
  const query = search.toString()
  return apiRequest<Task[]>(query ? `/tasks?${query}` : '/tasks', { signal })
}

export function createTask(body: CreateTaskRequest, signal?: AbortSignal) {
  return apiRequest<Task>('/tasks', { method: 'POST', body, signal })
}

export function updateTask(id: string, version: number, body: UpdateTaskRequest) {
  return apiRequest<Task>(`/tasks/${encodeURIComponent(id)}`, {
    method: 'PATCH',
    headers: { 'If-Match': String(version) },
    body,
  })
}

export function deleteTask(id: string, version: number) {
  return apiRequest<void>(`/tasks/${encodeURIComponent(id)}`, {
    method: 'DELETE',
    headers: { 'If-Match': String(version) },
  })
}

export function getDayPlan(date: string, signal?: AbortSignal) {
  return apiRequest<DayPlan>(`/day-plans/${encodeURIComponent(date)}`, { signal })
}

export function putDayPlan(date: string, body: PutDayPlanRequest) {
  return apiRequest<DayPlan>(`/day-plans/${encodeURIComponent(date)}`, {
    method: 'PUT',
    body,
  })
}

export function getSettings(signal?: AbortSignal) {
  return apiRequest<UserSettings>('/settings', { signal })
}

export function putSettings(body: UserSettings) {
  return apiRequest<UserSettings>('/settings', {
    method: 'PUT',
    body,
  })
}
