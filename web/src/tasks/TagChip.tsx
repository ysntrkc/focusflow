import { Check } from 'lucide-react'
import type { Tag } from '../api/phase1'
import { Button } from '../ui/Button'
import { projectDisplayColor } from './projectSwatches'

export function TagLabel({ tag }: { tag: Pick<Tag, 'name' | 'color'> }) {
  return (
    <span className="inline-flex min-w-0 items-center gap-1.5">
      <span
        aria-hidden="true"
        className="h-2 w-2 shrink-0 rounded-full"
        style={{ backgroundColor: projectDisplayColor(tag.color) }}
      />
      <span className="wrap-anywhere">{tag.name}</span>
    </span>
  )
}

export function TagChip({ tag, selected, disabled, onClick }: {
  tag: Tag
  selected: boolean
  disabled?: boolean
  onClick: () => void
}) {
  return (
    <Button
      aria-pressed={selected}
      disabled={disabled}
      className={selected ? 'min-w-11 max-w-full border-hema text-hema' : 'min-w-11 max-w-full'}
      onClick={onClick}
    >
      <TagLabel tag={tag} />
      {selected && <Check className="h-4 w-4 shrink-0" aria-hidden="true" />}
    </Button>
  )
}
