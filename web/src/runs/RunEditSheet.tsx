import { useState, type FormEvent } from 'react'
import { ApiError, getErrorMessage } from '../api/client'
import type { Project, Task } from '../api/phase1'
import { useUpdateRunMutation } from '../api/queries'
import type { Run } from '../api/runs'
import { Button } from '../ui/Button'
import { Sheet } from '../ui/Sheet'
import { TextField } from '../ui/TextField'
import { t } from '../i18n'

function toNullable(value: string): string | null {
  const trimmed = value.trim()
  return trimmed ? trimmed : null
}

function RunEditForm({
  run,
  projects,
  tasks,
  onClose,
}: {
  run: Run
  projects: Project[]
  tasks: Task[]
  onClose: () => void
}) {
  const [name, setName] = useState(run.name)
  const [projectId, setProjectId] = useState(run.projectId ?? '')
  const [taskId, setTaskId] = useState(run.taskId ?? '')
  const [note, setNote] = useState(run.note ?? '')
  const updateRun = useUpdateRunMutation()

  const canMarkFailed = run.status === 'RUNNING' || run.status === 'LOST'
  const canSave = Boolean(name.trim()) && !updateRun.isPending

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!canSave) return

    const trimmedName = name.trim()
    const nextProjectId = toNullable(projectId)
    const nextTaskId = toNullable(taskId)
    const nextNote = toNullable(note)

    updateRun.mutate(
      {
        id: run.id,
        version: run.version,
        patch: {
          ...(trimmedName !== run.name ? { name: trimmedName } : {}),
          ...(nextProjectId !== run.projectId ? { projectId: nextProjectId } : {}),
          ...(nextTaskId !== run.taskId ? { taskId: nextTaskId } : {}),
          ...(nextNote !== run.note ? { note: nextNote } : {}),
        },
      },
      {
        onSuccess: () => onClose(),
      },
    )
  }

  function handleMarkFailed() {
    if (updateRun.isPending || !canMarkFailed) return
    updateRun.mutate(
      {
        id: run.id,
        version: run.version,
        patch: { status: 'FAILED' },
      },
      {
        onSuccess: () => onClose(),
      },
    )
  }

  const saveError =
    updateRun.error && !(updateRun.error instanceof ApiError && updateRun.error.status === 409)
      ? getErrorMessage(updateRun.error, t('run.saveFailed'))
      : null

  const activeProjects = projects.filter((project) => !project.archived || project.id === run.projectId)
  const selectableTasks = tasks.filter(
    (task) => !projectId || task.projectId === projectId || task.id === taskId,
  )

  return (
    <form onSubmit={handleSubmit} className="space-y-4">
      <TextField
        id="run-edit-name"
        label={t('run.name')}
        maxLength={120}
        required
        value={name}
        onChange={(event) => setName(event.target.value)}
        disabled={updateRun.isPending}
      />

      <div>
        <label htmlFor="run-edit-project">{t('run.project')}</label>
        <select
          id="run-edit-project"
          value={projectId}
          onChange={(event) => setProjectId(event.target.value)}
          disabled={updateRun.isPending}
        >
          <option value="">{t('run.noProject')}</option>
          {activeProjects.map((project) => (
            <option key={project.id} value={project.id}>
              {project.name}
            </option>
          ))}
        </select>
      </div>

      <div>
        <label htmlFor="run-edit-task">{t('run.task')}</label>
        <select
          id="run-edit-task"
          value={taskId}
          onChange={(event) => setTaskId(event.target.value)}
          disabled={updateRun.isPending}
        >
          <option value="">{t('run.noTask')}</option>
          {selectableTasks.map((task) => (
            <option key={task.id} value={task.id}>
              {task.title}
            </option>
          ))}
        </select>
      </div>

      <div>
        <label htmlFor="run-edit-note">{t('run.note')}</label>
        <textarea
          id="run-edit-note"
          rows={3}
          maxLength={500}
          value={note}
          onChange={(event) => setNote(event.target.value)}
          disabled={updateRun.isPending}
        />
      </div>

      {saveError && (
        <p role="alert" className="error">
          {saveError}
        </p>
      )}

      <div className="flex flex-wrap items-center justify-between gap-2 pt-2">
        <div>
          {canMarkFailed && (
            <Button
              variant="danger"
              disabled={updateRun.isPending}
              onClick={handleMarkFailed}
            >
              {t('run.markFailed')}
            </Button>
          )}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <Button variant="ghost" onClick={onClose} disabled={updateRun.isPending}>
            {t('common.cancel')}
          </Button>
          <Button variant="primary" type="submit" disabled={!canSave}>
            {updateRun.isPending ? t('common.saving') : t('common.save')}
          </Button>
        </div>
      </div>
    </form>
  )
}

export function RunEditSheet({
  run,
  projects,
  tasks,
  onClose,
}: {
  run: Run | null
  projects: Project[]
  tasks: Task[]
  onClose: () => void
}) {
  return (
    <Sheet open={run !== null} title={t('run.editTitle')} onClose={onClose}>
      {run && (
        <RunEditForm
          key={`${run.id}:${run.version}`}
          run={run}
          projects={projects}
          tasks={tasks}
          onClose={onClose}
        />
      )}
    </Sheet>
  )
}
