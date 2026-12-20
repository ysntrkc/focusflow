import {
  useMutation,
  useQuery,
  useQueryClient,
  type QueryClient,
} from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { msUntilNextMidnightInTimeZone, todayInTimeZone } from '../lib/date'
import { uuidv7 } from '../lib/uuidv7'
import { useNotice } from '../shell/NoticeContext'
import {
  createApiToken,
  listApiTokens,
  listOAuthGrants,
  revokeApiToken,
  revokeOAuthGrant,
  type CreateApiTokenRequest,
} from './assistants'
import { ApiError } from './client'
import { getInsights } from './insights'
import {
  createMilestone,
  deleteMilestone,
  listMilestones,
  updateMilestone,
  type CreateMilestoneRequest,
  type MilestoneState,
  type UpdateMilestoneRequest,
} from './milestones'
import {
  createProject,
  createTag,
  createTask,
  deleteProject,
  deleteTag,
  deleteTask,
  getDayPlan,
  getSettings,
  listProjects,
  listTags,
  listTasks,
  putDayPlan,
  putSettings,
  updateProject,
  updateTag,
  updateTask,
  type CreateProjectRequest,
  type CreateTagRequest,
  type CreateTaskRequest,
  type DayPlan,
  type Task,
  type TaskStatus,
  type UpdateProjectRequest,
  type UpdateTagRequest,
  type UpdateTaskRequest,
  type UserSettings,
} from './phase1'

import {
  createSession,
  deleteSession,
  listSessions,
  resolveSession,
  trimSession,
  updateSession,
  type CreateSessionRequest,
  type ResolveSessionAction,
  type UpdateSessionRequest,
} from './timer'
import {
  deleteRun,
  listRuns,
  updateRun,
  type UpdateRunRequest,
} from './runs'
import { getWeek } from './week'
import { listProjectWordCounts } from './wordCounts'

export type TaskFilter = 'active' | 'done' | 'inbox' | 'all'
export type DayPlanUpdater = (confirmedTaskIds: readonly string[]) => string[]

export interface DayPlanMutationVariables {
  date?: string
  update: DayPlanUpdater
}

export class DayPlanNotLoadedError extends Error {
  constructor(message = 'Bugünün planı henüz yüklenmedi. Tekrar deneyin.') {
    super(message)
    this.name = 'DayPlanNotLoadedError'
  }
}

export const TASK_CONFLICT_NOTICE = 'Bu görev başka bir yerde değişti, son hali yüklendi'
export const PROJECT_CONFLICT_NOTICE = 'Bu proje başka bir yerde değişti, son hali yüklendi'
export const MILESTONE_CONFLICT_NOTICE = 'Bu kilometre taşı başka bir yerde değişti, son hali yüklendi'
export const SESSION_CONFLICT_NOTICE = 'Bu oturum başka bir yerde değişti, son hali yüklendi'
export const RUN_CONFLICT_NOTICE = 'Bu deney koşusu başka bir yerde değişti, son hali yüklendi'

const SEVEN_DAYS_MS = 7 * 24 * 60 * 60 * 1000

export const queryKeys = {
  projects: ['projects'] as const,
  allMilestones: ['milestones'] as const,
  milestones: (projectId: string | null, state: MilestoneState) =>
    ['milestones', projectId ?? 'all-projects', state] as const,
  tags: ['tags'] as const,
  settings: ['settings'] as const,
  dayPlan: (date: string) => ['day-plan', date] as const,
  tasks: (filter: TaskFilter) => ['tasks', filter] as const,
  allTasks: ['tasks'] as const,
  timer: ['timer'] as const,
  allSessions: ['sessions'] as const,
  sessions: (from: string, to: string) => ['sessions', from, to] as const,
  allWeeks: ['weeks'] as const,
  week: (weekStart: string) => ['weeks', weekStart] as const,
  allInsights: ['insights'] as const,
  insights: (weeks: number) => ['insights', weeks] as const,
  oauthGrants: ['oauth-grants'] as const,
  apiTokens: ['api-tokens'] as const,
  allRuns: ['runs'] as const,
  runs: (from: string, to: string) => ['runs', from, to] as const,
  runningRuns: ['runs', 'running'] as const,
  allWordCounts: ['word-counts'] as const,
  projectWordCounts: (projectId: string, from: string, to: string) =>
    ['word-counts', projectId, from, to] as const,
}

interface DayPlanQueueState {
  tail: Promise<void>
  pendingCount: number
  confirmedPlan: DayPlan | undefined
  needsInvalidate: boolean
}

const dayPlanQueuesByClient = new WeakMap<QueryClient, Map<string, DayPlanQueueState>>()

function getDayPlanQueue(queryClient: QueryClient, date: string): DayPlanQueueState {
  let byDate = dayPlanQueuesByClient.get(queryClient)
  if (!byDate) {
    byDate = new Map()
    dayPlanQueuesByClient.set(queryClient, byDate)
  }
  let queue = byDate.get(date)
  if (!queue) {
    queue = {
      tail: Promise.resolve(),
      pendingCount: 0,
      confirmedPlan: undefined,
      needsInvalidate: false,
    }
    byDate.set(date, queue)
  }
  return queue
}

function arraysEqual(a: readonly string[], b: readonly string[]): boolean {
  if (a.length !== b.length) return false
  for (let i = 0; i < a.length; i += 1) {
    if (a[i] !== b[i]) return false
  }
  return true
}

export function runSerializedDayPlanUpdate(
  queryClient: QueryClient,
  date: string,
  update: DayPlanUpdater,
): Promise<DayPlan> {
  if (!date) {
    return Promise.reject(
      new DayPlanNotLoadedError('Saat dilimi yüklenmeden gün planı güncellenemez.'),
    )
  }

  const queue = getDayPlanQueue(queryClient, date)
  const key = queryKeys.dayPlan(date)
  queue.pendingCount += 1

  const runStep = async (): Promise<DayPlan> => {
    let confirmed = queue.confirmedPlan
    if (!confirmed) {
      const state = queryClient.getQueryState<DayPlan>(key)
      if (state?.status !== 'success' || !state.data) {
        throw new DayPlanNotLoadedError()
      }
      confirmed = state.data
      queue.confirmedPlan = confirmed
    }

    const nextIds = update(confirmed.taskIds)
    if (arraysEqual(confirmed.taskIds, nextIds)) {
      return confirmed
    }

    await queryClient.cancelQueries({ queryKey: key })
    queryClient.setQueryData<DayPlan>(key, { date, taskIds: nextIds })
    queue.needsInvalidate = true

    try {
      const saved = await putDayPlan(date, { taskIds: nextIds })
      queue.confirmedPlan = saved
      queryClient.setQueryData<DayPlan>(key, saved)
      return saved
    } catch (error) {
      queryClient.setQueryData<DayPlan>(key, confirmed)
      throw error
    }
  }

  const resultPromise = queue.tail.then(runStep, runStep)

  queue.tail = resultPromise
    .then(
      () => undefined,
      () => undefined,
    )
    .finally(() => {
      queue.pendingCount -= 1
      if (queue.pendingCount === 0) {
        const shouldInvalidate = queue.needsInvalidate
        queue.confirmedPlan = undefined
        queue.needsInvalidate = false
        if (shouldInvalidate) {
          void queryClient.invalidateQueries({ queryKey: key })
        }
      }
    })

  return resultPromise
}

export function useSettingsQuery() {
  return useQuery({
    queryKey: queryKeys.settings,
    queryFn: ({ signal }) => getSettings(signal),
    retry: false,
  })
}

export function useTodayDate() {
  const settings = useSettingsQuery()
  const timeZone = settings.isSuccess && settings.data.timeZone ? settings.data.timeZone : null
  const [dateState, setDateState] = useState<{ timeZone: string; date: string } | null>(null)

  useEffect(() => {
    if (!timeZone) return

    let timerId: number | undefined

    const syncDate = () => {
      const nextDate = todayInTimeZone(timeZone)
      setDateState((current) =>
        current && current.timeZone === timeZone && current.date === nextDate
          ? current
          : { timeZone, date: nextDate },
      )
    }

    const scheduleNextMidnight = () => {
      window.clearTimeout(timerId)
      const delay = msUntilNextMidnightInTimeZone(timeZone)
      timerId = window.setTimeout(() => {
        syncDate()
        scheduleNextMidnight()
      }, delay)
    }

    syncDate()
    scheduleNextMidnight()

    const handleVisibilityChange = () => {
      if (document.visibilityState === 'visible') {
        syncDate()
        scheduleNextMidnight()
      }
    }

    document.addEventListener('visibilitychange', handleVisibilityChange)
    return () => {
      window.clearTimeout(timerId)
      document.removeEventListener('visibilitychange', handleVisibilityChange)
    }
  }, [timeZone])

  const date = timeZone
    ? (dateState?.timeZone === timeZone ? dateState.date : todayInTimeZone(timeZone))
    : ''

  return {
    date,
    timeZone,
    isReady: timeZone !== null,
    settings,
  }
}

export function useProjectsQuery(enabled = true) {
  return useQuery({
    queryKey: queryKeys.projects,
    queryFn: ({ signal }) => listProjects(signal),
    enabled,
    retry: false,
  })
}

export function useMilestonesQuery(
  projectId: string | null = null,
  state: MilestoneState = 'open',
  enabled = true,
) {
  return useQuery({
    queryKey: queryKeys.milestones(projectId, state),
    queryFn: ({ signal }) => listMilestones({ projectId, state }, signal),
    enabled,
    retry: false,
  })
}

export function useTagsQuery(refreshOnMount = false) {
  return useQuery({
    queryKey: queryKeys.tags,
    queryFn: ({ signal }) => listTags(signal),
    retry: false,
    refetchOnMount: refreshOnMount ? 'always' : true,
  })
}

export function useActiveTasksQuery(enabled = true) {
  return useQuery({
    queryKey: queryKeys.tasks('active'),
    queryFn: ({ signal }) => listTasks({ statuses: ['TODO', 'DOING', 'WAITING'] }, signal),
    enabled,
    retry: false,
  })
}

export function useDoneTasksQuery(enabled = true) {
  return useQuery({
    queryKey: queryKeys.tasks('done'),
    queryFn: ({ signal }) => {
      const since = new Date(Date.now() - SEVEN_DAYS_MS).toISOString()
      return listTasks({ statuses: ['DONE'], since }, signal)
    },
    enabled,
    retry: false,
  })
}

export function useInboxTasksQuery() {
  return useQuery({
    queryKey: queryKeys.tasks('inbox'),
    queryFn: ({ signal }) => listTasks({ statuses: ['INBOX'] }, signal),
    retry: false,
  })
}

export function useAllTasksQuery(enabled = true) {
  return useQuery({
    queryKey: queryKeys.tasks('all'),
    queryFn: ({ signal }) =>
      listTasks({ statuses: ['INBOX', 'TODO', 'DOING', 'WAITING', 'DONE', 'DROPPED'] }, signal),
    enabled,
    retry: false,
  })
}

export function useSessionsQuery(from: string, to: string, enabled = true) {
  return useQuery({
    queryKey: queryKeys.sessions(from, to),
    queryFn: ({ signal }) => listSessions({ from, to }, signal),
    enabled: enabled && Boolean(from) && Boolean(to),
    retry: false,
  })
}

export function useWeekQuery(weekStart: string) {
  return useQuery({
    queryKey: queryKeys.week(weekStart),
    queryFn: ({ signal }) => getWeek(weekStart, signal),
    enabled: Boolean(weekStart),
    retry: false,
  })
}

export function useDayPlanQuery(date: string, enabled = true) {
  return useQuery({
    queryKey: queryKeys.dayPlan(date),
    queryFn: ({ signal }) => getDayPlan(date, signal),
    enabled: enabled && Boolean(date),
    retry: false,
  })
}

export function useCreateTaskMutation() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (input: Omit<CreateTaskRequest, 'id'> & { id?: string }) =>
      createTask({ ...input, id: input.id ?? uuidv7() }),
    onSuccess: (task) => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
      if (task.status === 'WAITING' || task.status === 'DONE') {
        void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      }
    },
  })
}

export function useUpdateTaskMutation(showConflictNotice = true) {
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()

  return useMutation({
    mutationFn: ({ id, version, patch }: { id: string; version: number; patch: UpdateTaskRequest }) =>
      updateTask(id, version, patch),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        if (showConflictNotice) showNotice(TASK_CONFLICT_NOTICE)
        void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
        void queryClient.invalidateQueries({ queryKey: queryKeys.tags })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      }
    },
  })
}

export function useToggleTaskDoneMutation() {
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()

  return useMutation({
    mutationFn: ({ task, done }: { task: Task; done: boolean }) => {
      const nextStatus: TaskStatus = done ? 'DONE' : 'TODO'
      return updateTask(task.id, task.version, { status: nextStatus })
    },
    onMutate: async ({ task, done }) => {
      await queryClient.cancelQueries({ queryKey: queryKeys.allTasks })
      const previousActive = queryClient.getQueryData<Task[]>(queryKeys.tasks('active'))
      const previousDone = queryClient.getQueryData<Task[]>(queryKeys.tasks('done'))

      const nextTask: Task = {
        ...task,
        status: done ? 'DONE' : 'TODO',
        completedAt: done ? new Date().toISOString() : null,
      }

      if (done) {
        queryClient.setQueryData<Task[]>(queryKeys.tasks('active'), (list) =>
          list?.filter((item) => item.id !== task.id),
        )
        queryClient.setQueryData<Task[]>(queryKeys.tasks('done'), (list) =>
          list ? [nextTask, ...list.filter((item) => item.id !== task.id)] : [nextTask],
        )
      } else {
        queryClient.setQueryData<Task[]>(queryKeys.tasks('done'), (list) =>
          list?.filter((item) => item.id !== task.id),
        )
        queryClient.setQueryData<Task[]>(queryKeys.tasks('active'), (list) =>
          list ? [...list.filter((item) => item.id !== task.id), nextTask] : [nextTask],
        )
      }

      return { previousActive, previousDone }
    },
    onError: (error, _vars, context) => {
      if (context?.previousActive !== undefined) {
        queryClient.setQueryData(queryKeys.tasks('active'), context.previousActive)
      }
      if (context?.previousDone !== undefined) {
        queryClient.setQueryData(queryKeys.tasks('done'), context.previousDone)
      }
      if (error instanceof ApiError && error.status === 409) {
        showNotice(TASK_CONFLICT_NOTICE)
      }
    },
    onSettled: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
    },
  })
}

export function useDeleteTaskMutation() {
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()

  return useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) => deleteTask(id, version),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
      void queryClient.invalidateQueries({ queryKey: ['day-plan'] })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        showNotice(TASK_CONFLICT_NOTICE)
        void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
      }
    },
  })
}

export function usePutDayPlanMutation(defaultDate?: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: ({ date, update }: DayPlanMutationVariables) =>
      runSerializedDayPlanUpdate(queryClient, date ?? defaultDate ?? '', update),
  })
}

export function useCreateProjectMutation() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (input: Omit<CreateProjectRequest, 'id'> & { id?: string }) =>
      createProject({ ...input, id: input.id ?? uuidv7() }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.projects })
    },
  })
}

export function useUpdateProjectMutation() {
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()

  return useMutation({
    mutationFn: ({ id, version, patch }: { id: string; version: number; patch: UpdateProjectRequest }) =>
      updateProject(id, version, patch),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.projects })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        showNotice(PROJECT_CONFLICT_NOTICE)
        void queryClient.invalidateQueries({ queryKey: queryKeys.projects })
      }
    },
  })
}

export function useDeleteProjectMutation() {
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()

  return useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) => deleteProject(id, version),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.projects })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        showNotice(PROJECT_CONFLICT_NOTICE)
        void queryClient.invalidateQueries({ queryKey: queryKeys.projects })
      }
    },
  })
}

export function useCreateMilestoneMutation() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (input: Omit<CreateMilestoneRequest, 'id'> & { id?: string }) =>
      createMilestone({ ...input, id: input.id ?? uuidv7() }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
    },
  })
}

export function useUpdateMilestoneMutation(showConflictNotice = true) {
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()

  return useMutation({
    mutationFn: ({ id, version, patch }: { id: string; version: number; patch: UpdateMilestoneRequest }) =>
      updateMilestone(id, version, patch),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        if (showConflictNotice) showNotice(MILESTONE_CONFLICT_NOTICE)
        void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
      }
    },
  })
}

export function useDeleteMilestoneMutation() {
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()

  return useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) => deleteMilestone(id, version),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        showNotice(MILESTONE_CONFLICT_NOTICE)
        void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
      }
    },
  })
}

export function useCreateTagMutation() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (input: Omit<CreateTagRequest, 'id'>) => createTag({ ...input, id: uuidv7() }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: queryKeys.tags }),
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        return queryClient.invalidateQueries({ queryKey: queryKeys.tags })
      }
    },
  })
}

export function useUpdateTagMutation() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ id, version, patch }: { id: string; version: number; patch: UpdateTagRequest }) =>
      updateTag(id, version, patch),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      return queryClient.invalidateQueries({ queryKey: queryKeys.tags })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        return queryClient.invalidateQueries({ queryKey: queryKeys.tags })
      }
    },
  })
}

export function useDeleteTagMutation() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) => deleteTag(id, version),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      return queryClient.invalidateQueries({ queryKey: queryKeys.tags })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        return queryClient.invalidateQueries({ queryKey: queryKeys.tags })
      }
    },
  })
}

export function usePutSettingsMutation() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (settings: UserSettings) => putSettings(settings),
    onSuccess: (updated) => {
      queryClient.setQueryData(queryKeys.settings, updated)
      void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
    },
  })
}

export function useUpdateSessionMutation() {
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()

  return useMutation({
    mutationFn: ({
      id,
      version,
      patch,
    }: {
      id: string
      version: number
      patch: UpdateSessionRequest
    }) => updateSession(id, version, patch),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allSessions })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        showNotice(SESSION_CONFLICT_NOTICE)
        void queryClient.invalidateQueries({ queryKey: queryKeys.allSessions })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      }
    },
  })
}

export function useCreateSessionMutation() {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (input: Omit<CreateSessionRequest, 'id'> & { id?: string }) =>
      createSession({ ...input, id: input.id ?? uuidv7() }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allSessions })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
    },
  })
}

export function useTrimSessionMutation() {
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()

  return useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) => trimSession(id, version),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allSessions })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        showNotice(SESSION_CONFLICT_NOTICE)
        void queryClient.invalidateQueries({ queryKey: queryKeys.allSessions })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      }
    },
  })
}

export function useResolveSessionMutation() {
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()

  return useMutation({
    mutationFn: ({
      id,
      version,
      action,
    }: {
      id: string
      version: number
      action: ResolveSessionAction
    }) => resolveSession(id, version, { action }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allSessions })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        const isVersionConflict = typeof error.problem.serverVersion === 'number'
        if (!isVersionConflict && error.problem.detail) {
          showNotice(error.problem.detail)
        } else {
          showNotice(SESSION_CONFLICT_NOTICE)
        }
        void queryClient.invalidateQueries({ queryKey: queryKeys.allSessions })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      }
    },
  })
}

export function useDeleteSessionMutation() {
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()

  return useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) => deleteSession(id, version),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allSessions })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allMilestones })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        showNotice(SESSION_CONFLICT_NOTICE)
        void queryClient.invalidateQueries({ queryKey: queryKeys.allSessions })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks })
        void queryClient.invalidateQueries({ queryKey: queryKeys.allInsights })
      }
    },
  })
}

export function useOAuthGrantsQuery() {
  return useQuery({
    queryKey: queryKeys.oauthGrants,
    queryFn: ({ signal }) => listOAuthGrants(signal),
    retry: false,
  })
}

export function useRevokeOAuthGrantMutation() {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: async (id: string) => {
      try {
        await revokeOAuthGrant(id)
      } catch (error) {
        if (!(error instanceof ApiError && error.status === 404)) throw error
      }
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: queryKeys.oauthGrants }),
  })
}

export function useApiTokensQuery() {
  return useQuery({
    queryKey: queryKeys.apiTokens,
    queryFn: ({ signal }) => listApiTokens(signal),
    retry: false,
  })
}

export function useCreateApiTokenMutation() {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (body: CreateApiTokenRequest) => createApiToken(body),
    gcTime: 0,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: queryKeys.apiTokens }),
  })
}

export function useRevokeApiTokenMutation() {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: async (id: string) => {
      try {
        await revokeApiToken(id)
      } catch (error) {
        if (!(error instanceof ApiError && error.status === 404)) throw error
      }
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: queryKeys.apiTokens }),
  })
}

export function useRunsQuery(from: string, to: string, enabled = true) {
  return useQuery({
    queryKey: queryKeys.runs(from, to),
    queryFn: ({ signal }) => listRuns({ from, to }, signal),
    enabled: enabled && Boolean(from && to),
  })
}

export function useRunningRunsQuery(enabled = true) {
  return useQuery({
    queryKey: queryKeys.runningRuns,
    queryFn: ({ signal }) => listRuns({ status: 'RUNNING' }, signal),
    enabled,
    refetchInterval: 60_000,
  })
}

export function useUpdateRunMutation() {
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()

  return useMutation({
    mutationFn: ({
      id,
      version,
      patch,
    }: {
      id: string
      version: number
      patch: UpdateRunRequest
    }) => updateRun(id, version, patch),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allRuns })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        showNotice(RUN_CONFLICT_NOTICE)
        void queryClient.invalidateQueries({ queryKey: queryKeys.allRuns })
      }
    },
  })
}

export function useDeleteRunMutation() {
  const queryClient = useQueryClient()
  const { showNotice } = useNotice()

  return useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) => deleteRun(id, version),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.allRuns })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        showNotice(RUN_CONFLICT_NOTICE)
        void queryClient.invalidateQueries({ queryKey: queryKeys.allRuns })
      }
    },
  })
}

export function useProjectWordCountsQuery(
  projectId: string | null,
  from: string,
  to: string,
  enabled = true,
) {
  return useQuery({
    queryKey: queryKeys.projectWordCounts(projectId ?? '', from, to),
    queryFn: ({ signal }) => listProjectWordCounts(projectId!, from, to, signal),
    enabled: enabled && Boolean(projectId && from && to),
  })
}

export function useInsightsQuery(weeks: number, enabled = true) {
  return useQuery({
    queryKey: queryKeys.insights(weeks),
    queryFn: ({ signal }) => getInsights(weeks, signal),
    enabled,
  })
}
