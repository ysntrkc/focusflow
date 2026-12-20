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
          label="Başlık"
          maxLength={120}
          value={title}
          onChange={(event) => setTitle(event.target.value)}
          required
        />

        <div className="grid gap-4 sm:grid-cols-3">
          <TextField
            id="milestone-due-on"
            label="Son tarih"
            type="date"
            value={dueOn}
            onChange={(event) => setDueOn(event.target.value)}
            required
          />
          <TextField
            id="milestone-estimate-hours"
            label="Tahmini süre (saat)"
            type="number"
            min={1}
            max={2000}
            step={1}
            placeholder="Örn. 10"
            value={estimateHours}
            onChange={(event) => setEstimateHours(event.target.value)}
          />
          <TextField
            id="milestone-target-words"
            label="Hedef kelime"
            type="number"
            min={1}
            max={1000000}
            step={1}
            placeholder="Örn. 20000"
            value={targetWords}
            onChange={(event) => setTargetWords(event.target.value)}
          />
        </div>

        {saveError && (
          <p role="alert" className="error">
            {getErrorMessage(saveError, 'Kilometre taşı kaydedilemedi. Tekrar deneyin.')}
          </p>
        )}

        <div className="flex flex-wrap items-center justify-end gap-2 pt-2">
          <Button variant="ghost" onClick={onClose}>
            Vazgeç
          </Button>
          <Button variant="primary" type="submit" disabled={!canSave || isPending}>
            {isPending ? 'Kaydediliyor…' : 'Kaydet'}
          </Button>
        </div>

        {milestone && (
          <section aria-label="Bağlı görevler" className="space-y-3 border-t border-line pt-4">
            <div className="flex items-baseline justify-between gap-2">
              <h3 className="text-[0.875rem] font-semibold text-ink">
                Bağlı görevler ({linkedCount})
              </h3>
            </div>
            {linkedCount === 0 && (
              <p className="muted">Bağlı görev yok — ilerleme görünmez</p>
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
                {getErrorMessage(linkError, 'Görev bağlantısı güncellenemedi. Tekrar deneyin.')}
              </p>
            )}
          </section>
        )}

        {milestone && (
          <div className="space-y-3 border-t border-line pt-4">
            <div className="flex flex-wrap items-center gap-2">
              <Button onClick={handleToggleDone} disabled={isPending}>
                {milestone.doneAt === null ? 'Tamamlandı işaretle' : 'Yeniden aç'}
              </Button>
              {!confirmDelete && (
                <Button variant="danger" onClick={() => setConfirmDelete(true)} disabled={isPending}>
                  Kilometre taşını sil
                </Button>
              )}
            </div>

            {confirmDelete && (
              <div className="space-y-2">
                <p className="text-[0.875rem] text-ink">Bu kilometre taşını silmek istiyor musunuz?</p>
                <div className="flex flex-wrap items-center gap-2">
                  <Button variant="danger" onClick={handleConfirmDelete} disabled={deleteMilestone.isPending}>
                    {deleteMilestone.isPending ? 'Siliniyor…' : 'Silmeyi onayla'}
                  </Button>
                  <Button variant="ghost" onClick={() => setConfirmDelete(false)}>
                    Vazgeç
                  </Button>
                </div>
              </div>
            )}

            {deleteError && (
              <p role="alert" className="error">
                {getErrorMessage(deleteError, 'Kilometre taşı silinemedi. Tekrar deneyin.')}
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
      title={milestone ? 'Kilometre taşını düzenle' : 'Yeni kilometre taşı'}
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
