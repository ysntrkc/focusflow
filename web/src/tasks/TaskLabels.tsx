import type { Project, Tag } from '../api/phase1'
import { projectDisplayColor } from './projectSwatches'
import { TagLabel } from './TagChip'

/** A task's project and tags as one row of small chips; nothing when it has neither. */
export function TaskLabels({ label, project, tags }: {
  label: string
  project: Project | undefined
  tags: Tag[]
}) {
  if (!project && tags.length === 0) return null
  return (
    <ul aria-label={label} className="flex flex-wrap items-center gap-1 text-[0.875rem] text-ink-soft">
      {project && (
        <li className="inline-flex max-w-full items-center gap-1.5 pr-2">
          <span
            aria-hidden="true"
            className="h-2 w-2 shrink-0 rounded-full"
            style={{ backgroundColor: projectDisplayColor(project.color) }}
          />
          <span className="wrap-anywhere">{project.name}</span>
        </li>
      )}
      {tags.map((tag) => (
        <li key={tag.id} className="max-w-full rounded-control border border-line px-2">
          <TagLabel tag={tag} />
        </li>
      ))}
    </ul>
  )
}
