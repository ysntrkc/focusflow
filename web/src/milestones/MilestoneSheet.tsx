import { useRef, useState, type FormEvent } from 'react'
import { ApiError, getErrorMessage } from '../api/client'
import type { Milestone } from '../api/milestones'
import type { Task } from '../api/phase1'
import {
  useCreateMilestoneMutation,
  useDeleteMilestoneMutation,
  useUpdateMilestoneMutation,
  useUpdateTaskMutation,
} from '../api/queries'
import { Button } from '../ui/Button'
import { Sheet } from '../ui/Sheet'
import { TextField } from '../ui/TextField'
import { t } from '../i18n'

export interface MilestoneSheetProps {
  open: boolean
  projectId: string
  milestone: Milestone | null
  openProjectTasks: Task[]
  onClose: () => void
}

function parseOptionalInt(raw: string): number | null {
  const trimmed = raw.trim()
  if (!trimmed) return null
  const parsed = Number(trimmed)
  return Number.isInteger(parsed) ? parsed : null
}

function MilestoneForm({
  projectId,
  milestone,
  openProjectTasks,
  onClose,
}: {
  projectId: string
  milestone: Milestone | null
  openProjectTasks: Task[]
  onClose: () => void
}) {
  const formRef = useRef<HTMLFormElement>(null)
  const [title, setTitle] = useState(milestone?.title ?? '')
  const [dueOn, setDueOn] = useState(milestone?.dueOn ?? '')
  const [estimateHours, setEstimateHours] = useState(
    milestone?.estimateHours != null ? String(milestone.estimateHours) : '',
  )
  const [targetWords, setTargetWords] = useState(
    milestone?.targetWords != null ? String(milestone.targetWords) : '',
  )
  const [confirmDelete, setConfirmDelete] = useState(false)
  const [pendingTaskId, setPendingTaskId] = useState<string | null>(null)

  const createMilestone = useCreateMilestoneMutation()
  const updateMilestone = useUpdateMilestoneMutation()
  const deleteMilestone = useDeleteMilestoneMutation()
  const updateTask = useUpdateTaskMutation()

  const isPending = createMilestone.isPending || updateMilestone.isPending || deleteMilestone.isPending
  const canSave = Boolean(title.trim() && dueOn.trim())

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!canSave || isPending) return
    const trimmedTitle = title.trim()
    const parsedEstimate = parseOptionalInt(estimateHours)
    const parsedTargetWords = parseOptionalInt(targetWords)

    if (!milestone) {
      createMilestone.mutate(
        {
          projectId,
          title: trimmedTitle,
          dueOn,
          estimateHours: parsedEstimate,
          ...(parsedTargetWords !== null ? { targetWords: parsedTargetWords } : {}),
        },
        { onSuccess: onClose },
      )
      return
    }

    const patch: {
      title?: string
      dueOn?: string
      estimateHours?: number | null
      targetWords?: number | null
    } = {}
    if (trimmedTitle !== milestone.title) patch.title = trimmedTitle
    if (dueOn !== milestone.dueOn) patch.dueOn = dueOn
    if (parsedEstimate !== milestone.estimateHours) patch.estimateHours = parsedEstimate
    if (parsedTargetWords !== milestone.targetWords) patch.targetWords = parsedTargetWords

    updateMilestone.mutate(
      { id: milestone.id, version: milestone.version, patch },
      { onSuccess: onClose },
    )
  }

  function handleToggleDone() {
    if (!milestone || isPending) return
    updateMilestone.mutate(
      { id: milestone.id, version: milestone.version, patch: { done: milestone.doneAt === null } },
      { onSuccess: onClose },
    )
  }

  function handleConfirmDelete() {
    if (!milestone || isPending) return
    deleteMilestone.mutate(
      { id: milestone.id, version: milestone.version },
      { onSuccess: onClose },
    )
  }

  function handleToggleTaskLink(task: Task, linked: boolean) {
    if (!milestone || pendingTaskId !== null) return
    setPendingTaskId(task.id)
    updateTask.mutate(
      {
        id: task.id,
        version: task.version,
        patch: { milestoneId: linked ? milestone.id : null },
      },
      {
        onSettled: () => setPendingTaskId(null),
      },
    )
  }

  const saveError = createMilestone.error ?? (
    updateMilestone.error && !(updateMilestone.error instanceof ApiError && updateMilestone.error.status === 409)
      ? updateMilestone.error
      : null
  )
  const deleteError =
    deleteMilestone.error && !(deleteMilestone.error instanceof ApiError && deleteMilestone.error.status === 409)
      ? deleteMilestone.error
      : null
  const linkError =
    updateTask.error && !(updateTask.error instanceof ApiError && updateTask.error.status === 409)
      ? updateTask.error
      : null

  const linkedCount = milestone?.forecast.linkedTasks ?? 0

  return (
    <form ref={formRef} onSubmit={handleSubmit}>
      <fieldset className="min-w-0 space-y-4" disabled={isPending}>
        <TextField
          id="milestone-title"
          label={t('milestone.title')}
          maxLength={120}
          value={title}
          onChange={(event) => setTitle(event.target.value)}
          required
        />

        <div className="grid gap-4 sm:grid-cols-3">
          <TextField
            id="milestone-due-on"
            label={t('milestone.dueOn')}
            type="date"
            value={dueOn}
            onChange={(event) => setDueOn(event.target.value)}
            required
          />
          <TextField
            id="milestone-estimate-hours"
            label={t('milestone.estimateHours')}
            type="number"
            min={1}
            max={2000}
            step={1}
            placeholder={t('milestone.estimatePlaceholder')}
            value={estimateHours}
            onChange={(event) => setEstimateHours(event.target.value)}
          />
          <TextField
            id="milestone-target-words"
            label={t('milestone.targetWords')}
            type="number"
            min={1}
            max={1000000}
            step={1}
            placeholder={t('milestone.targetWordsPlaceholder')}
            value={targetWords}
            onChange={(event) => setTargetWords(event.target.value)}
          />
        </div>

        {saveError && (
          <p role="alert" className="error">
            {getErrorMessage(saveError, t('milestone.saveFailed'))}
          </p>
        )}

        <div className="flex flex-wrap items-center justify-end gap-2 pt-2">
          <Button variant="ghost" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button variant="primary" type="submit" disabled={!canSave || isPending}>
            {isPending ? t('common.saving') : t('common.save')}
          </Button>
        </div>

        {milestone && (
          <section aria-label={t('milestone.linkedTasks')} className="space-y-3 border-t border-line pt-4">
            <div className="flex items-baseline justify-between gap-2">
              <h3 className="text-[0.875rem] font-semibold text-ink">
                {t('milestone.linkedTasksCount', { count: linkedCount })}
              </h3>
            </div>
            {linkedCount === 0 && (
              <p className="muted">{t('milestone.noLinkedTasks')}</p>
            )}
            {openProjectTasks.length > 0 && (
              <ul className="divide-y divide-line border-y border-line">
                {openProjectTasks.map((task) => {
                  const checked = task.milestoneId === milestone.id
                  return (
                    <li key={task.id} className="py-2">
                      <label className="flex cursor-pointer items-center gap-2.5 text-[0.875rem] font-normal text-ink">
                        <input
                          type="checkbox"
                          checked={checked}
                          disabled={pendingTaskId !== null}
                          onChange={(event) => handleToggleTaskLink(task, event.target.checked)}
                          className="h-4 w-4 cursor-pointer"
                        />
                        <span className="min-w-0 wrap-anywhere">{task.title}</span>
                      </label>
                    </li>
                  )
                })}
              </ul>
            )}
            {linkError && (
              <p role="alert" className="error">
                {getErrorMessage(linkError, t('milestone.linkFailed'))}
              </p>
            )}
          </section>
        )}

        {milestone && (
          <div className="space-y-3 border-t border-line pt-4">
            <div className="flex flex-wrap items-center gap-2">
              <Button onClick={handleToggleDone} disabled={isPending}>
                {milestone.doneAt === null ? t('milestone.markDone') : t('milestone.reopen')}
              </Button>
              {!confirmDelete && (
                <Button variant="danger" onClick={() => setConfirmDelete(true)} disabled={isPending}>
                  {t('milestone.delete')}
                </Button>
              )}
            </div>

            {confirmDelete && (
              <div className="space-y-2">
                <p className="text-[0.875rem] text-ink">{t('milestone.deleteConfirm')}</p>
                <div className="flex flex-wrap items-center gap-2">
                  <Button variant="danger" onClick={handleConfirmDelete} disabled={deleteMilestone.isPending}>
                    {deleteMilestone.isPending ? t('common.deleting') : t('common.confirmDelete')}
                  </Button>
                  <Button variant="ghost" onClick={() => setConfirmDelete(false)}>
                    {t('common.cancel')}
                  </Button>
                </div>
              </div>
            )}

            {deleteError && (
              <p role="alert" className="error">
                {getErrorMessage(deleteError, t('milestone.deleteFailed'))}
              </p>
            )}
          </div>
        )}
      </fieldset>
    </form>
  )
}

export function MilestoneSheet({
  open,
  projectId,
  milestone,
  openProjectTasks,
  onClose,
}: MilestoneSheetProps) {
  return (
    <Sheet
      open={open}
      title={milestone ? t('milestone.edit') : t('milestone.new')}
      onClose={onClose}
    >
      {open && (
        <MilestoneForm
          key={milestone ? `${milestone.id}:${milestone.version}` : `new:${projectId}`}
          projectId={projectId}
          milestone={milestone}
          openProjectTasks={openProjectTasks}
          onClose={onClose}
        />
      )}
    </Sheet>
  )
}
