import { Archive, ArchiveRestore, Check, Pencil, Plus } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { ApiError, getErrorMessage } from '../api/client'
import type { Project, Task, UpdateProjectRequest } from '../api/phase1'
import { useCreateProjectMutation, useUpdateProjectMutation } from '../api/queries'
import { MilestonesSection } from '../milestones/MilestonesSection'
import { Button } from '../ui/Button'
import { TextField } from '../ui/TextField'
import { ProjectWordCountsSection } from '../wordcounts/ProjectWordCountsSection'
import { DEFAULT_PROJECT_COLOR, PROJECT_SWATCHES, projectDisplayColor } from './projectSwatches'
import { t } from '../i18n'

export interface ProjectsSectionProps {
  projects: Project[]
  selectedProjectId: string | null
  onSelectProject: (projectId: string | null) => void
  openProjectTasks?: Task[]
  initialMilestoneId?: string | null
  onInitialMilestoneHandled?: () => void
}

function SwatchPicker({
  value,
  onChange,
  groupLabel,
}: {
  value: string
  onChange: (hex: string) => void
  groupLabel: string
}) {
  return (
    <div role="radiogroup" aria-label={groupLabel} className="flex flex-wrap items-center gap-2">
      {PROJECT_SWATCHES.map((swatch) => {
        const selected = value.toLowerCase() === swatch.hex.toLowerCase()
        return (
          <button
            key={swatch.hex}
            type="button"
            role="radio"
            aria-checked={selected}
            aria-label={swatch.label}
            onClick={() => onChange(swatch.hex)}
            className="inline-flex h-8 w-8 items-center justify-center rounded-full border border-line"
            style={{ backgroundColor: swatch.cssVar }}
          >
            {selected && <Check className="h-4 w-4 text-hema-ink" aria-hidden="true" />}
          </button>
        )
      })}
    </div>
  )
}

function ProjectEditForm({
  project,
  isPending,
  onSave,
  onCancel,
}: {
  project: Project
  isPending: boolean
  onSave: (variables: { id: string; version: number; patch: UpdateProjectRequest }) => void
  onCancel: () => void
}) {
  const [baseVersion] = useState(project.version)
  const [editName, setEditName] = useState(project.name)
  const [editColor, setEditColor] = useState(project.color)

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const trimmed = editName.trim()
    if (!trimmed || isPending) return
    onSave({
      id: project.id,
      version: baseVersion,
      patch: { name: trimmed, color: editColor },
    })
  }

  return (
    <form onSubmit={handleSubmit} className="space-y-3">
      <TextField
        id={`edit-project-${project.id}`}
        label={t('projects.name')}
        value={editName}
        onChange={(event) => setEditName(event.target.value)}
        required
      />
      <SwatchPicker
        value={editColor}
        onChange={setEditColor}
        groupLabel={t('projects.colorOf', { name: project.name })}
      />
      <div className="flex items-center gap-2">
        <Button variant="primary" type="submit" disabled={isPending}>
          {t('common.save')}
        </Button>
        <Button variant="ghost" onClick={onCancel}>
          {t('common.cancel')}
        </Button>
      </div>
    </form>
  )
}

export function ProjectsSection({
  projects,
  selectedProjectId,
  onSelectProject,
  openProjectTasks = [],
  initialMilestoneId = null,
  onInitialMilestoneHandled,
}: ProjectsSectionProps) {
  const [manageOpen, setManageOpen] = useState(false)
  const [newName, setNewName] = useState('')
  const [newColor, setNewColor] = useState(DEFAULT_PROJECT_COLOR)
  const [editingId, setEditingId] = useState<string | null>(null)

  const createProject = useCreateProjectMutation()
  const updateProject = useUpdateProjectMutation()

  const activeProjects = projects.filter((project) => !project.archived)
  const archivedProjects = projects.filter((project) => project.archived)
  const selectedProject = selectedProjectId
    ? projects.find((project) => project.id === selectedProjectId) ?? null
    : null

  function handleCreate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const trimmed = newName.trim()
    if (!trimmed || createProject.isPending) return

    createProject.mutate(
      { name: trimmed, color: newColor },
      {
        onSuccess: () => {
          setNewName('')
          setNewColor(DEFAULT_PROJECT_COLOR)
        },
      },
    )
  }

  function handleSaveEdit(variables: {
    id: string
    version: number
    patch: UpdateProjectRequest
  }) {
    updateProject.mutate(variables, {
      onSuccess: () => setEditingId(null),
    })
  }

  function toggleArchive(project: Project) {
    updateProject.mutate(
      { id: project.id, version: project.version, patch: { archived: !project.archived } },
      {
        onSuccess: () => {
          if (!project.archived && selectedProjectId === project.id) {
            onSelectProject(null)
          }
        },
      },
    )
  }

  const updateError = updateProject.error
    && !(updateProject.error instanceof ApiError && updateProject.error.status === 409)
    ? getErrorMessage(updateProject.error, t('projects.updateFailed'))
    : null

  const filterButtonClass = (active: boolean) =>
    [
      'inline-flex min-h-11 items-center gap-2 rounded-[8px] border px-3 py-1.5 text-[0.875rem] font-semibold lg:min-h-9',
      active
        ? 'border-hema bg-hema/10 text-hema'
        : 'border-line bg-surface text-ink-soft hover:text-ink',
    ].join(' ')

  return (
    <section aria-label={t('projects.title')} className="space-y-3">
      <div className="flex flex-wrap items-center gap-2">
        <button
          type="button"
          aria-pressed={selectedProjectId === null}
          onClick={() => onSelectProject(null)}
          className={filterButtonClass(selectedProjectId === null)}
        >
          {t('common.all')}
        </button>

        {activeProjects.map((project) => (
          <button
            key={project.id}
            type="button"
            aria-pressed={selectedProjectId === project.id}
            onClick={() => onSelectProject(selectedProjectId === project.id ? null : project.id)}
            className={filterButtonClass(selectedProjectId === project.id)}
          >
            <span
              className="h-2.5 w-2.5 shrink-0 rounded-full"
              style={{ backgroundColor: projectDisplayColor(project.color) }}
              aria-hidden="true"
            />
            <span>{project.name}</span>
          </button>
        ))}

        <Button
          variant="ghost"
          aria-expanded={manageOpen}
          onClick={() => setManageOpen((open) => !open)}
        >
          <Plus className="h-4 w-4" aria-hidden="true" />
          <span>{t('projects.title')}</span>
        </Button>
      </div>

      {manageOpen && (
        <div className="space-y-5 border-t border-b border-line py-5">
          <form onSubmit={handleCreate} className="space-y-3">
            <div className="flex flex-col gap-3 sm:flex-row sm:items-end">
              <TextField
                id="new-project-name"
                label={t('projects.new')}
                placeholder={t('projects.newPlaceholder')}
                value={newName}
                onChange={(event) => setNewName(event.target.value)}
                className="flex-1"
                required
              />
              <Button variant="primary" type="submit" disabled={createProject.isPending || !newName.trim()}>
                {t('projects.add')}
              </Button>
            </div>
            <SwatchPicker
              value={newColor}
              onChange={setNewColor}
              groupLabel={t('projects.newColor')}
            />
            {createProject.isError && (
              <p role="alert" className="error">
                {getErrorMessage(createProject.error, t('projects.createFailed'))}
              </p>
            )}
          </form>

          {projects.length > 0 && (
            <ul className="divide-y divide-line border-t border-line">
              {[...activeProjects, ...archivedProjects].map((project) => {
                const isEditing = editingId === project.id
                return (
                  <li key={project.id} className="py-3">
                    {isEditing ? (
                      <ProjectEditForm
                        key={`${project.id}:${project.version}`}
                        project={project}
                        isPending={updateProject.isPending}
                        onSave={handleSaveEdit}
                        onCancel={() => setEditingId(null)}
                      />
                    ) : (
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <div className="flex items-center gap-2.5">
                          <span
                            className="h-3 w-3 shrink-0 rounded-full"
                            style={{ backgroundColor: projectDisplayColor(project.color) }}
                            aria-hidden="true"
                          />
                          <span className={project.archived ? 'text-ink-soft line-through' : 'font-semibold text-ink'}>
                            {project.name}
                          </span>
                          {project.archived && (
                            <span className="muted">{t('projects.archived')}</span>
                          )}
                        </div>
                        <div className="flex items-center gap-1">
                          <Button
                            variant="ghost"
                            aria-label={t('projects.editNamed', { name: project.name })}
                            onClick={() => {
                              updateProject.reset()
                              setEditingId(project.id)
                            }}
                          >
                            <Pencil className="h-4 w-4" aria-hidden="true" />
                            <span>{t('common.edit')}</span>
                          </Button>
                          <Button
                            variant="ghost"
                            aria-label={project.archived
                              ? t('projects.unarchiveNamed', { name: project.name })
                              : t('projects.archiveNamed', { name: project.name })}
                            onClick={() => toggleArchive(project)}
                            disabled={updateProject.isPending}
                          >
                            {project.archived ? (
                              <>
                                <ArchiveRestore className="h-4 w-4" aria-hidden="true" />
                                <span>{t('projects.unarchive')}</span>
                              </>
                            ) : (
                              <>
                                <Archive className="h-4 w-4" aria-hidden="true" />
                                <span>{t('projects.archive')}</span>
                              </>
                            )}
                          </Button>
                        </div>
                      </div>
                    )}
                  </li>
                )
              })}
            </ul>
          )}

          {updateError && (
            <p role="alert" className="error">
              {updateError}
            </p>
          )}
        </div>
      )}

      {(selectedProject || activeProjects.length > 0) && (
        <MilestonesSection
          key={selectedProject ? `milestones:${selectedProject.id}` : 'milestones:all'}
          project={selectedProject}
          projects={projects}
          openProjectTasks={openProjectTasks}
          initialMilestoneId={initialMilestoneId}
          onInitialMilestoneHandled={onInitialMilestoneHandled}
        />
      )}

      {selectedProject && (
        <ProjectWordCountsSection key={`words:${selectedProject.id}`} project={selectedProject} />
      )}
    </section>
  )
}
