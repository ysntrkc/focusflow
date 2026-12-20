import { useRef, useState, type FormEvent } from 'react'
import { ApiError, getErrorMessage } from '../api/client'
import type { Milestone } from '../api/milestones'
import type { Project, Tag, Task, TaskStatus } from '../api/phase1'
import {
  useAllTasksQuery,
  useDeleteTaskMutation,
  useMilestonesQuery,
  useTagsQuery,
  useUpdateTaskMutation,
} from '../api/queries'
import { uuidv7 } from '../lib/uuidv7'
import { Button } from '../ui/Button'
import { RecordConflict } from '../ui/RecordConflict'
import { Sheet } from '../ui/Sheet'
import { TextField } from '../ui/TextField'
import { ChecklistEditor, MAX_CHECKLIST_ITEMS } from './ChecklistEditor'
import { parseTaskEstimateMinutes } from './estimateInput'
import { TagChip } from './TagChip'

const statusOptions: { value: TaskStatus; label: string }[] = [
  { value: 'DOING', label: 'Yapılıyor' },
  { value: 'TODO', label: 'Yapılacak' },
  { value: 'WAITING', label: 'Bekleniyor' },
  { value: 'INBOX', label: 'Gelen kutusu' },
  { value: 'DONE', label: 'Bitti' },
  { value: 'DROPPED', label: 'Bırakıldı' },
]

export interface TaskEditSheetProps {
  task: Task | null
  projects: Project[]
  onClose: () => void
}

function toNullable(value: string): string | null {
  const trimmed = value.trim()
  return trimmed ? trimmed : null
}

function changed<T>(before: T, after: T): T | undefined {
  return before === after ? undefined : after
}

function taskDraft(task: Task) {
  return {
    title: task.title,
    projectId: task.projectId ?? '',
    milestoneId: task.milestoneId ?? '',
    status: task.status,
    waitingOn: task.waitingOn ?? '',
    followUpOn: task.followUpOn ?? '',
    checklist: task.checklist,
    newItemText: '',
    tagIds: task.tagIds,
    nextStep: task.nextStep ?? '',
    notes: task.notes ?? '',
    link: task.link ?? '',
    dueOn: task.dueOn ?? '',
    focusMinutes: task.focusMinutes === null ? '' : String(task.focusMinutes),
    estimateMinutes: task.estimateMinutes === null ? '' : String(task.estimateMinutes),
    resumeNote: task.resumeNote ?? '',
    returnLink: task.returnLink ?? '',
  }
}

function TaskServerChanges({ base, server, projects, milestones, tags }: {
  base: Task
  server: Task
  projects: Project[]
  milestones: Milestone[]
  tags: Tag[]
}) {
  const projectName = projects.find((project) => project.id === server.projectId)?.name
  const milestoneTitle = milestones.find((milestone) => milestone.id === server.milestoneId)?.title
  const statusLabel = statusOptions.find((option) => option.value === server.status)?.label
  const fields = [
    ['Başlık', base.title, server.title],
    ['Proje', base.projectId, server.projectId, projectName],
    ['Kilometre taşı', base.milestoneId, server.milestoneId, milestoneTitle],
    ['Durum', base.status, server.status, statusLabel],
    ['Ne bekleniyor?', base.waitingOn, server.waitingOn],
    ['Takip tarihi', base.followUpOn, server.followUpOn],
    ['Sonraki adım', base.nextStep, server.nextStep],
    ['Notlar', base.notes, server.notes],
    ['Bağlantı', base.link, server.link],
    ['Son tarih', base.dueOn, server.dueOn],
    ['Odak süresi (dk)', base.focusMinutes, server.focusMinutes],
    ['Tahmini süre (dk)', base.estimateMinutes, server.estimateMinutes],
    ['Kaldığın yer', base.resumeNote, server.resumeNote],
    ['Dönüş bağlantısı', base.returnLink, server.returnLink],
  ] as const
  const changedFields = fields.filter(([, before, after]) => before !== after)
  const checklistChanged = JSON.stringify(base.checklist) !== JSON.stringify(server.checklist)
  const tagsChanged = JSON.stringify(base.tagIds) !== JSON.stringify(server.tagIds)

  return (
    <>
      <p className="font-semibold">Sunucudaki değişiklikler</p>
      <dl className="space-y-2 wrap-anywhere text-ink-soft">
        {changedFields.map(([label, , after, formatted]) => (
          <div key={label}>
            <dt className="font-semibold">{label}</dt>
            <dd className="whitespace-pre-wrap">{formatted ?? after ?? 'Boş'}</dd>
          </div>
        ))}
        {checklistChanged && (
          <div>
            <dt className="font-semibold">Kontrol listesi</dt>
            <dd>{server.checklist.length ? (
              <ul className="list-disc pl-5">
                {server.checklist.map((item) => (
                  <li key={item.id}><span>{item.text}</span> ({item.done ? 'tamamlandı' : 'açık'})</li>
                ))}
              </ul>
            ) : 'Boş'}</dd>
          </div>
        )}
        {tagsChanged && (
          <div>
            <dt className="font-semibold">Etiketler</dt>
            <dd>{server.tagIds.map((id) => tags.find((tag) => tag.id === id)?.name ?? id).join(', ') || 'Boş'}</dd>
          </div>
        )}
      </dl>
      {changedFields.length === 0 && !checklistChanged && !tagsChanged && (
        <p className="muted">Düzenlenebilir alanlar aynı.</p>
      )}
    </>
  )
}

function TaskEditForm({
  task,
  projects,
  onClose,
}: {
  task: Task
  projects: Project[]
  onClose: () => void
}) {
  const formRef = useRef<HTMLFormElement>(null)
  const [base, setBase] = useState(task)
  const [draft, setDraft] = useState(() => taskDraft(task))
  const [confirmDelete, setConfirmDelete] = useState(false)
  const [conflict, setConflict] = useState<{ version: number; snapshot?: Task } | null>(null)

  const updateTask = useUpdateTaskMutation(false)
  const deleteTask = useDeleteTaskMutation()
  const tags = useTagsQuery(true)
  const serverTasks = useAllTasksQuery(conflict !== null)
  const latest = serverTasks.data?.find((candidate) => candidate.id === task.id)
  // Once shown, this snapshot is the version the user can authorize.
  if (conflict && !conflict.snapshot && serverTasks.isSuccess && latest && latest.version >= conflict.version) {
    setConflict({ ...conflict, snapshot: latest })
  }
  const reviewed = conflict?.snapshot

  const {
    title, projectId, milestoneId, status, waitingOn, followUpOn, checklist, newItemText, tagIds,
    nextStep, notes, link, dueOn, focusMinutes, estimateMinutes, resumeNote, returnLink,
  } = draft
  const projectMilestones = useMilestonesQuery(projectId || null, 'open', Boolean(projectId))
  const openMilestones = projectMilestones.data ?? []
  const hasBlankItem = checklist.some((item) => !item.text.trim())
  const pendingItem = newItemText.trim()
  const checklistFull = checklist.length >= MAX_CHECKLIST_ITEMS && Boolean(pendingItem)
  const refreshingSelectedTags = tagIds !== base.tagIds && tags.isFetching
  const canSave = Boolean(title.trim() && !hasBlankItem && !checklistFull && !refreshingSelectedTags)
  const isPending = updateTask.isPending || deleteTask.isPending

  const selectableProjects = projects.filter(
    (project) => !project.archived || project.id === base.projectId,
  )

  function changeField<K extends keyof typeof draft>(field: K, value: (typeof draft)[K]) {
    setDraft((current) => ({ ...current, [field]: value }))
  }

  function handleProjectChange(nextProjectId: string) {
    setDraft((current) => ({
      ...current,
      projectId: nextProjectId,
      milestoneId: current.projectId === nextProjectId ? current.milestoneId : '',
    }))
  }

  function showConflict(error: Error, submittedVersion: number) {
    if (error instanceof ApiError && error.status === 409) {
      setConflict({ version: error.problem.serverVersion ?? submittedVersion + 1 })
      setConfirmDelete(false)
    }
  }

  function save(version: number) {
    if (!canSave || isPending) return

    const trimmedTitle = title.trim()
    const parsedFocus = focusMinutes.trim() === '' ? null : Number(focusMinutes)
    const normalizedFocus = Number.isFinite(parsedFocus) ? parsedFocus : null
    const parsedEstimate = parseTaskEstimateMinutes(estimateMinutes)
    if (parsedEstimate.error) return
    const normalizedEstimate = parsedEstimate.minutes
    const items = pendingItem ? [...checklist, { id: uuidv7(), text: pendingItem, done: false }] : checklist

    updateTask.mutate(
      {
        id: task.id,
        version,
        patch: {
          title: changed(base.title, trimmedTitle),
          projectId: changed(base.projectId, toNullable(projectId)),
          milestoneId: changed(base.milestoneId, toNullable(milestoneId)),
          status: changed(base.status, status),
          waitingOn: changed(base.waitingOn, toNullable(waitingOn)),
          followUpOn: changed(base.followUpOn, toNullable(followUpOn)),
          checklist: items !== base.checklist
            ? items.map((item) => ({ ...item, text: item.text.trim() }))
            : undefined,
          tagIds: changed(base.tagIds, tagIds),
          nextStep: changed(base.nextStep, toNullable(nextStep)),
          notes: changed(base.notes, toNullable(notes)),
          link: changed(base.link, toNullable(link)),
          dueOn: changed(base.dueOn, toNullable(dueOn)),
          focusMinutes: changed(base.focusMinutes, normalizedFocus),
          estimateMinutes: changed(base.estimateMinutes, normalizedEstimate),
          resumeNote: changed(base.resumeNote, toNullable(resumeNote)),
          returnLink: changed(base.returnLink, toNullable(returnLink)),
        },
      },
      {
        onSuccess: onClose,
        onError: (error) => showConflict(error, version),
      },
    )
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!conflict) save(base.version)
  }

  function loadServer(snapshot: Task) {
    setBase(snapshot)
    setDraft(taskDraft(snapshot))
    setConflict(null)
    updateTask.reset()
    deleteTask.reset()
    formRef.current?.querySelector('input')?.focus()
  }

  function handleConfirmDelete() {
    if (isPending || conflict) return
    deleteTask.mutate(
      { id: task.id, version: base.version },
      { onSuccess: onClose, onError: (error) => showConflict(error, base.version) },
    )
  }

  const updateError = updateTask.error && !(updateTask.error instanceof ApiError && updateTask.error.status === 409)
    ? getErrorMessage(updateTask.error, 'Görev kaydedilemedi. Tekrar deneyin.')
    : null

  const deleteError = deleteTask.error && !(deleteTask.error instanceof ApiError && deleteTask.error.status === 409)
    ? getErrorMessage(deleteTask.error, 'Görev silinemedi. Tekrar deneyin.')
    : null

  return (
    <form ref={formRef} onSubmit={handleSubmit}>
      <fieldset className="min-w-0 space-y-4" disabled={isPending}>
        {conflict && (
          <RecordConflict
            onLoadServer={reviewed ? () => loadServer(reviewed) : undefined}
            onSaveDraft={reviewed && canSave ? () => {
              if (formRef.current?.reportValidity()) save(reviewed.version)
            } : undefined}
          >
            {reviewed ? (
              <TaskServerChanges
                base={base}
                server={reviewed}
                projects={projects}
                milestones={openMilestones}
                tags={tags.data ?? []}
              />
            ) : serverTasks.isFetching ? (
              <p role="status" className="muted">Sunucudaki hâli yükleniyor…</p>
            ) : (
              <>
                <p className="error">Görevin sunucudaki hâli alınamadı.</p>
                <Button onClick={() => { void serverTasks.refetch() }}>Tekrar dene</Button>
              </>
            )}
          </RecordConflict>
        )}
        <TextField
          id="task-edit-title"
          label="Başlık"
          value={title}
          onChange={(event) => changeField('title', event.target.value)}
          required
        />

        <div className="grid gap-4 sm:grid-cols-2">
          <div>
            <label htmlFor="task-edit-project">Proje</label>
            <select
              id="task-edit-project"
              value={projectId}
              onChange={(event) => handleProjectChange(event.target.value)}
            >
              <option value="">Proje yok</option>
              {selectableProjects.map((project) => (
                <option key={project.id} value={project.id}>
                  {project.name}{project.archived ? ' (arşivde)' : ''}
                </option>
              ))}
            </select>
          </div>

          <div>
            <label htmlFor="task-edit-status">Durum</label>
            <select
              id="task-edit-status"
              value={status}
              onChange={(event) => changeField('status', event.target.value as TaskStatus)}
            >
              {statusOptions.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.label}
                </option>
              ))}
            </select>
          </div>
        </div>

        {projectId && (
          <div>
            <label htmlFor="task-edit-milestone">Kilometre taşı</label>
            <select
              id="task-edit-milestone"
              value={milestoneId}
              onChange={(event) => changeField('milestoneId', event.target.value)}
            >
              <option value="">Kilometre taşı yok</option>
              {milestoneId && !openMilestones.some((m) => m.id === milestoneId) && (
                <option value={milestoneId}>Mevcut kilometre taşı</option>
              )}
              {openMilestones.map((milestone) => (
                <option key={milestone.id} value={milestone.id}>
                  {milestone.title}
                </option>
              ))}
            </select>
          </div>
        )}

        {status === 'WAITING' && (
          <div className="grid gap-4 sm:grid-cols-2">
            <TextField
              id="task-edit-waiting-on"
              label="Ne bekleniyor?"
              value={waitingOn}
              maxLength={200}
              onChange={(event) => changeField('waitingOn', event.target.value)}
            />
            <TextField
              id="task-edit-follow-up"
              label="Takip tarihi"
              type="date"
              value={followUpOn}
              onChange={(event) => changeField('followUpOn', event.target.value)}
            />
          </div>
        )}

        <TextField
          id="task-edit-next-step"
          label="Sonraki adım"
          value={nextStep}
          onChange={(event) => changeField('nextStep', event.target.value)}
        />

        <div>
          <label htmlFor="task-edit-notes">Notlar</label>
          <textarea
            id="task-edit-notes"
            rows={3}
            value={notes}
            onChange={(event) => changeField('notes', event.target.value)}
          />
        </div>

        <TextField
          id="task-edit-link"
          label="Bağlantı"
          inputMode="url"
          value={link}
          onChange={(event) => changeField('link', event.target.value)}
          placeholder="https://…"
        />

        <div className="grid gap-4 sm:grid-cols-3">
          <TextField
            id="task-edit-due-on"
            label="Son tarih"
            type="date"
            value={dueOn}
            onChange={(event) => changeField('dueOn', event.target.value)}
          />
          <div className="space-y-1">
            <TextField
              id="task-edit-estimate-minutes"
              label="Tahmini süre (dk / sa)"
              type="text"
              inputMode="text"
              placeholder="Örn. 45 veya 1.5 sa"
              value={estimateMinutes}
              onChange={(event) => changeField('estimateMinutes', event.target.value)}
            />
            {(() => {
              const parsed = parseTaskEstimateMinutes(estimateMinutes)
              if (parsed.error) {
                return <p role="alert" className="error text-[0.75rem]">{parsed.error}</p>
              }
              if (parsed.usedHours && parsed.minutes !== null) {
                return <p className="muted text-[0.75rem]">= {parsed.minutes} dk</p>
              }
              return null
            })()}
          </div>
          <TextField
            id="task-edit-focus-minutes"
            label="Odak süresi (dk)"
            type="number"
            min={1}
            max={180}
            value={focusMinutes}
            onChange={(event) => changeField('focusMinutes', event.target.value)}
          />
        </div>

        <div>
          <label htmlFor="task-edit-resume-note">Kaldığın yer</label>
          <textarea
            id="task-edit-resume-note"
            rows={2}
            value={resumeNote}
            onChange={(event) => changeField('resumeNote', event.target.value)}
          />
        </div>

        <TextField
          id="task-edit-return-link"
          label="Dönüş bağlantısı"
          inputMode="url"
          value={returnLink}
          onChange={(event) => changeField('returnLink', event.target.value)}
          placeholder="https://…"
        />

        <ChecklistEditor
          items={checklist}
          onChange={(items) => changeField('checklist', items)}
          newText={newItemText}
          onNewTextChange={(text) => changeField('newItemText', text)}
        />
        {hasBlankItem && <p className="error">Liste maddesine metin yaz veya maddeyi sil.</p>}
        {checklistFull && <p className="error">Yeni maddeyi kaydetmek için listeden bir madde sil veya metni temizle.</p>}

        <fieldset className="space-y-2 border-t border-line pt-2">
          <legend className="text-[0.875rem] font-semibold">Etiketler</legend>
          {tags.isFetching && <p role="status" className="muted">Etiketler yükleniyor…</p>}
          {tags.isError && (
            <div className="space-y-2">
              <p role="alert" className="error">Etiketler yüklenemedi. Tekrar dene.</p>
              <Button onClick={() => { void tags.refetch() }}>Tekrar dene</Button>
            </div>
          )}
          {tags.isSuccess && !tags.isFetching && tags.data.length === 0 && (
            <p className="muted">Ayarlar’dan etiket ekle.</p>
          )}
          <div className="flex flex-wrap gap-2">
            {tags.data?.map((tag) => (
              <TagChip
                key={tag.id}
                tag={tag}
                selected={tagIds.includes(tag.id)}
                disabled={tags.isFetching}
                onClick={() => changeField('tagIds',
                  tagIds.includes(tag.id) ? tagIds.filter((id) => id !== tag.id) : [...tagIds, tag.id],
                )}
              />
            ))}
          </div>
        </fieldset>

        {updateError && <p role="alert" className="error">{updateError}</p>}
        {deleteError && <p role="alert" className="error">{deleteError}</p>}

        <div className="flex flex-wrap items-center justify-end gap-2 pt-2">
          <Button variant="ghost" onClick={onClose}>
            Vazgeç
          </Button>
          <Button variant="primary" type="submit" disabled={Boolean(conflict) || !canSave}>
            {updateTask.isPending ? 'Kaydediliyor…' : 'Kaydet'}
          </Button>
        </div>

        <div className="border-t border-line pt-4">
          {!confirmDelete ? (
            <Button variant="danger" onClick={() => setConfirmDelete(true)} disabled={Boolean(conflict)}>
              Görevi sil
            </Button>
          ) : (
            <div className="space-y-3">
              <p className="text-[0.875rem] text-ink">Bu görevi silmek istiyor musunuz?</p>
              <div className="flex flex-wrap items-center gap-2">
                <Button
                  variant="danger"
                  onClick={handleConfirmDelete}
                  disabled={deleteTask.isPending}
                >
                  {deleteTask.isPending ? 'Siliniyor…' : 'Silmeyi onayla'}
                </Button>
                <Button variant="ghost" onClick={() => setConfirmDelete(false)}>
                  Vazgeç
                </Button>
              </div>
            </div>
          )}
        </div>
      </fieldset>
    </form>
  )
}

export function TaskEditSheet({ task, projects, onClose }: TaskEditSheetProps) {
  return (
    <Sheet open={task !== null} title="Görevi düzenle" onClose={onClose}>
      {task && (
        <TaskEditForm
          key={task.id}
          task={task}
          projects={projects}
          onClose={onClose}
        />
      )}
    </Sheet>
  )
}
