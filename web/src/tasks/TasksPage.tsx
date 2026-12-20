import { ChevronDown, ChevronRight, Trash2 } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { useSearchParams } from 'react-router'
import { getErrorMessage } from '../api/client'
import type { Project, Tag, Task } from '../api/phase1'
import {
  useActiveTasksQuery,
  useCreateTaskMutation,
  useDayPlanQuery,
  useDeleteTaskMutation,
  useDoneTasksQuery,
  useProjectsQuery,
  usePutDayPlanMutation,
  useTagsQuery,
  useTodayDate,
  useToggleTaskDoneMutation,
} from '../api/queries'
import { formatShortCalendarDate } from '../lib/date'
import { formatTaskProgress } from '../milestones/forecast'
import { useTimer, useTimerCommands } from '../timer/TimerProvider'
import { Button } from '../ui/Button'
import { TextField } from '../ui/TextField'
import { ProjectsSection } from './ProjectsSection'
import { projectDisplayColor } from './projectSwatches'
import { TagChip, TagLabel } from './TagChip'
import { TaskEditSheet } from './TaskEditSheet'
import { TaskRowMenu } from './TaskRowMenu'
import { t } from '../i18n'

interface TaskRowProps {
  task: Task
  project: Project | undefined
  tags: Tag[]
  inToday: boolean
  hasFutureFollowUp: boolean
  dayPlanReady: boolean
  canStartFiveMin: boolean
  isTimerCommandPending: boolean
  confirmingDelete: boolean
  onToggleDone: (task: Task, done: boolean) => void
  onOpenEdit: (task: Task) => void
  onAddToToday: (taskId: string) => void
  onStartFiveMin: (taskId: string) => void
  onRequestDelete: (taskId: string) => void
  onConfirmDelete: (task: Task) => void
  onCancelDelete: () => void
  isDeleting: boolean
}

function TaskRow({
  task,
  project,
  tags,
  inToday,
  hasFutureFollowUp,
  dayPlanReady,
  canStartFiveMin,
  isTimerCommandPending,
  confirmingDelete,
  onToggleDone,
  onOpenEdit,
  onAddToToday,
  onStartFiveMin,
  onRequestDelete,
  onConfirmDelete,
  onCancelDelete,
  isDeleting,
}: TaskRowProps) {
  const isDone = task.status === 'DONE'
  const focused = formatTaskProgress(task.focusedSeconds, task.estimateMinutes)

  return (
    <li className="py-3.5">
      <div className="flex items-start gap-3">
        <div className="pt-0.5">
          <input
            type="checkbox"
            checked={isDone}
            onChange={() => onToggleDone(task, !isDone)}
            aria-label={t('tasks.markDone', { title: task.title })}
            className="h-5 w-5 cursor-pointer"
          />
        </div>

        <div className="min-w-0 flex-1 space-y-1">
          <button
            type="button"
            onClick={() => onOpenEdit(task)}
            className={[
              'block min-h-11 min-w-11 text-left text-[1rem] leading-[1.45] wrap-anywhere hover:underline lg:min-h-0',
              isDone ? 'text-ink-soft line-through' : 'font-semibold text-ink',
            ].join(' ')}
          >
            {task.title}
          </button>

          {task.nextStep && (
            <p className="muted">{task.nextStep}</p>
          )}

          {task.status === 'WAITING' && (
            <div className="muted space-y-1">
              {task.waitingOn && <p className="wrap-anywhere">{task.waitingOn}</p>}
              {task.followUpOn && (
                <p>{t('tasks.followUp')} <time dateTime={task.followUpOn}>{formatShortCalendarDate(task.followUpOn)}</time></p>
              )}
            </div>
          )}

          {(project || task.dueOn || focused) && (
            <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-[0.875rem] text-ink-soft">
              {project && (
                <span className="inline-flex items-center gap-1.5">
                  <span
                    className="h-2 w-2 rounded-full"
                    style={{ backgroundColor: projectDisplayColor(project.color) }}
                    aria-hidden="true"
                  />
                  <span>{project.name}</span>
                </span>
              )}
              {task.dueOn && <span>{t('tasks.due', { date: task.dueOn })}</span>}
              {focused && <span className="duration-num text-dab">{focused}</span>}
            </div>
          )}

          {tags.length > 0 && (
            <ul aria-label={t('tasks.tagsLabel')} className="flex flex-wrap gap-1 text-[0.875rem] text-ink-soft">
              {tags.map((tag) => (
                <li key={tag.id} className="max-w-full rounded-control border border-line px-2">
                  <TagLabel tag={tag} />
                </li>
              ))}
            </ul>
          )}
        </div>

        <div className="flex shrink-0 items-center gap-1.5">
          {hasFutureFollowUp ? (
            <span className="px-2 text-[0.875rem] text-ink-soft">{t('tasks.followingUp')}</span>
          ) : (
            <Button
              variant="ghost"
              onClick={() => onAddToToday(task.id)}
              disabled={inToday || !dayPlanReady}
            >
              {inToday ? t('tasks.inToday') : t('tasks.addToToday')}
            </Button>
          )}
          {!isDone && (
            <TaskRowMenu
              taskTitle={task.title}
              canStartFiveMin={canStartFiveMin}
              isPending={isTimerCommandPending}
              onStartFiveMin={() => onStartFiveMin(task.id)}
            />
          )}
          <button
            type="button"
            aria-label={t('tasks.deleteNamed', { title: task.title })}
            onClick={() => onRequestDelete(task.id)}
            className="inline-flex min-h-11 min-w-11 items-center justify-center rounded-[8px] text-ink-soft hover:text-danger lg:min-h-9 lg:min-w-9"
          >
            <Trash2 className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>
      </div>

      {confirmingDelete && (
        <div className="mt-3 flex flex-wrap items-center gap-2 pl-8">
          <span className="text-[0.875rem] text-ink">{t('task.deleteConfirm')}</span>
          <Button
            variant="danger"
            disabled={isDeleting}
            onClick={() => onConfirmDelete(task)}
          >
            {t('common.confirmDelete')}
          </Button>
          <Button variant="ghost" onClick={onCancelDelete}>
            {t('common.cancel')}
          </Button>
        </div>
      )}
    </li>
  )
}

export function TasksPage() {
  const [searchParams, setSearchParams] = useSearchParams()
  const [selectedProjectId, setSelectedProjectId] = useState<string | null>(() => searchParams.get('project'))
  const [selectedTagId, setSelectedTagId] = useState<string | null>(null)
  const initialMilestoneId = searchParams.get('milestone')
  const [newTitle, setNewTitle] = useState('')
  const [showDone, setShowDone] = useState(false)
  const [editingTask, setEditingTask] = useState<Task | null>(null)
  const [confirmDeleteId, setConfirmDeleteId] = useState<string | null>(null)

  const { date: todayDate, isReady: dateReady, settings } = useTodayDate()
  const { snapshot: timerSnapshot } = useTimer()
  const timerCommands = useTimerCommands()
  const projects = useProjectsQuery()
  const tags = useTagsQuery()
  const activeTasks = useActiveTasksQuery()
  const doneTasks = useDoneTasksQuery()
  const dayPlan = useDayPlanQuery(todayDate, dateReady)

  const createTask = useCreateTaskMutation()
  const toggleDone = useToggleTaskDoneMutation()
  const deleteTask = useDeleteTaskMutation()
  const putDayPlan = usePutDayPlanMutation(todayDate)
  const dayPlanReady = dateReady && dayPlan.isSuccess
  const canStartFiveMin = timerSnapshot?.status === 'IDLE'

  function handleStartFiveMinutes(taskId: string) {
    void timerCommands.start({
      phase: 'FOCUS',
      durationSeconds: 300,
      taskId,
    })
  }

  const projectById = new Map<string, Project>()
  for (const project of projects.data ?? []) {
    projectById.set(project.id, project)
  }

  const availableTags = tags.data ?? []
  const selectedTag = availableTags.find((tag) => tag.id === selectedTagId)
  const matchesFilters = (task: Task) =>
    (selectedProjectId === null || task.projectId === selectedProjectId)
    && (!selectedTag || task.tagIds.includes(selectedTag.id))

  const filteredActiveTasks = (activeTasks.data ?? []).filter(matchesFilters)
  const doingTasks = filteredActiveTasks.filter((task) => task.status === 'DOING')
  const todoTasks = filteredActiveTasks.filter((task) => task.status === 'TODO')
  const waitingTasks = filteredActiveTasks.filter((task) => task.status === 'WAITING')
  const filteredDoneTasks = (doneTasks.data ?? []).filter(matchesFilters)

  const todayIds = new Set(dayPlan.data?.taskIds ?? [])

  function handleQuickCreate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const trimmed = newTitle.trim()
    if (!trimmed || createTask.isPending) return

    createTask.mutate(
      {
        title: trimmed,
        status: 'TODO',
        projectId: selectedProjectId ?? undefined,
      },
      {
        onSuccess: () => setNewTitle(''),
      },
    )
  }

  function handleAddToToday(taskId: string) {
    if (!dayPlanReady) return
    putDayPlan.mutate({
      date: todayDate,
      update: (confirmedIds) => (confirmedIds.includes(taskId) ? [...confirmedIds] : [...confirmedIds, taskId]),
    })
  }

  function handleConfirmDelete(task: Task) {
    deleteTask.mutate(
      { id: task.id, version: task.version },
      {
        onSuccess: () => {
          setConfirmDeleteId(null)
          if (editingTask?.id === task.id) setEditingTask(null)
        },
      },
    )
  }

  const renderRows = (tasks: Task[]) => (
    <ul className="divide-y divide-line border-t border-b border-line">
      {tasks.map((task) => (
        <TaskRow
          key={task.id}
          task={task}
          project={task.projectId ? projectById.get(task.projectId) : undefined}
          tags={availableTags.filter((tag) => task.tagIds.includes(tag.id))}
          inToday={todayIds.has(task.id)}
          hasFutureFollowUp={Boolean(todayDate && task.status === 'WAITING' && task.followUpOn && task.followUpOn > todayDate)}
          dayPlanReady={dayPlanReady}
          canStartFiveMin={canStartFiveMin}
          isTimerCommandPending={timerCommands.isPending}
          confirmingDelete={confirmDeleteId === task.id}
          onToggleDone={(target, done) => toggleDone.mutate({ task: target, done })}
          onOpenEdit={setEditingTask}
          onAddToToday={handleAddToToday}
          onStartFiveMin={handleStartFiveMinutes}
          onRequestDelete={(id) => setConfirmDeleteId(id)}
          onConfirmDelete={handleConfirmDelete}
          onCancelDelete={() => setConfirmDeleteId(null)}
          isDeleting={deleteTask.isPending}
        />
      ))}
    </ul>
  )

  const renderGroup = (title: string, tasks: Task[]) => {
    if (tasks.length === 0) return null
    return (
      <section aria-label={title} className="space-y-2">
        <h2 className="text-[1rem] font-semibold text-ink-soft">{title}</h2>
        {renderRows(tasks)}
      </section>
    )
  }

  return (
    <div className="space-y-7">
      <header>
        <h1>{t('tasks.title')}</h1>
      </header>

      <ProjectsSection
        projects={projects.data ?? []}
        selectedProjectId={selectedProjectId}
        onSelectProject={(projectId) => {
          setSelectedProjectId(projectId)
          if (searchParams.has('milestone') || searchParams.has('project')) {
            const next = new URLSearchParams(searchParams)
            next.delete('milestone')
            if (projectId) {
              next.set('project', projectId)
            } else {
              next.delete('project')
            }
            setSearchParams(next, { replace: true })
          }
        }}
        openProjectTasks={activeTasks.data ?? []}
        initialMilestoneId={initialMilestoneId}
        onInitialMilestoneHandled={() => {
          if (!searchParams.has('milestone')) return
          const next = new URLSearchParams(searchParams)
          next.delete('milestone')
          setSearchParams(next, { replace: true })
        }}
      />

      <form onSubmit={handleQuickCreate} className="space-y-2">
        <TextField
          id="new-task-title"
          label={t('tasks.newTask')}
          hideLabel
          placeholder={t('tasks.newTaskPlaceholder')}
          value={newTitle}
          onChange={(event) => setNewTitle(event.target.value)}
          disabled={createTask.isPending}
        />
        {createTask.isError && (
          <p role="alert" className="error">
            {getErrorMessage(createTask.error, t('tasks.createFailed'))}
          </p>
        )}
      </form>

      {availableTags.length > 0 && (
        <div role="group" aria-label={t('tasks.tagFilter')} className="flex flex-wrap gap-2">
          <Button
            aria-pressed={!selectedTag}
            className={!selectedTag ? 'border-hema bg-hema/10 text-hema' : ''}
            onClick={() => setSelectedTagId(null)}
          >
            {t('common.all')}
          </Button>
          {availableTags.map((tag) => (
            <TagChip
              key={tag.id}
              tag={tag}
              selected={selectedTag?.id === tag.id}
              onClick={() => setSelectedTagId(tag.id)}
            />
          ))}
        </div>
      )}
      {tags.isError && (
        <div className="space-y-2">
          <p role="alert" className="error">{t('task.tagsLoadFailed')}</p>
          <Button onClick={() => { void tags.refetch() }}>{t('common.retry')}</Button>
        </div>
      )}

      {(settings.isError || dayPlan.isError) && (
        <div role="alert" className="space-y-2">
          <p className="error">
            {getErrorMessage(
              settings.error ?? dayPlan.error,
              t('tasks.dayPlanLoadFailed'),
            )}
          </p>
          <Button
            onClick={() => {
              if (settings.isError) {
                void settings.refetch()
              } else {
                void dayPlan.refetch()
              }
            }}
          >
            {t('common.retry')}
          </Button>
        </div>
      )}

      {putDayPlan.isError && (
        <p role="alert" className="error">
          {getErrorMessage(putDayPlan.error, t('tasks.dayPlanUpdateFailed'))}
        </p>
      )}

      {activeTasks.isPending && (
        <p role="status" className="muted">{t('tasks.loading')}</p>
      )}

      {activeTasks.isError && (
        <div role="alert" className="space-y-2">
          <p className="error">
            {getErrorMessage(activeTasks.error, t('tasks.loadFailed'))}
          </p>
          <Button onClick={() => { void activeTasks.refetch() }}>{t('common.retry')}</Button>
        </div>
      )}

      {!activeTasks.isPending && !activeTasks.isError && (
        <div className="space-y-7">
          {doingTasks.length === 0 && todoTasks.length === 0 && waitingTasks.length === 0 && (
            <p className="muted">
              {selectedTag ? t('tasks.emptyForTag') : t('tasks.empty')}
            </p>
          )}

          {renderGroup(t('task.status.DOING'), doingTasks)}
          {renderGroup(t('task.status.TODO'), todoTasks)}
          {renderGroup(t('task.status.WAITING'), waitingTasks)}

          <section aria-label={t('task.status.DONE')} className="space-y-2">
            <button
              type="button"
              aria-expanded={showDone}
              onClick={() => setShowDone((open) => !open)}
              className="inline-flex min-h-11 items-center gap-1.5 text-[1rem] font-semibold text-ink-soft hover:text-ink lg:min-h-9"
            >
              {showDone ? (
                <ChevronDown className="h-4 w-4" aria-hidden="true" />
              ) : (
                <ChevronRight className="h-4 w-4" aria-hidden="true" />
              )}
              <span>{t('tasks.doneLast7')}</span>
              <span className="duration-num text-[0.875rem]">({filteredDoneTasks.length})</span>
            </button>

            {showDone && (
              filteredDoneTasks.length === 0 ? (
                <p className="muted">{t('tasks.noneDoneLast7')}</p>
              ) : (
                renderRows(filteredDoneTasks)
              )
            )}
          </section>
        </div>
      )}

      <TaskEditSheet
        task={editingTask}
        projects={projects.data ?? []}
        onClose={() => setEditingTask(null)}
      />
    </div>
  )
}
