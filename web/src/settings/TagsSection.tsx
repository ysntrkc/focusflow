import { Check, Pencil, Trash2 } from 'lucide-react'
import { useId, useState, type FormEvent } from 'react'
import { ApiError, getErrorMessage } from '../api/client'
import type { Tag } from '../api/phase1'
import { useCreateTagMutation, useDeleteTagMutation, useTagsQuery, useUpdateTagMutation } from '../api/queries'
import { DEFAULT_PROJECT_COLOR, PROJECT_SWATCHES } from '../tasks/projectSwatches'
import { TagLabel } from '../tasks/TagChip'
import { Button } from '../ui/Button'
import { Dialog } from '../ui/Dialog'
import { RecordConflict } from '../ui/RecordConflict'
import { TextField } from '../ui/TextField'
import { t } from '../i18n'

function isConflict(error: unknown): error is ApiError {
  return error instanceof ApiError && error.status === 409
}

function tagSaveError(error: Error) {
  if (isConflict(error)) {
    return t('tags.nameTaken')
  }
  return getErrorMessage(error, t('tags.saveFailed'))
}

function TagFields({ name, color, originalColor = color, nameLabel, onNameChange, onColorChange }: {
  name: string
  color: string
  originalColor?: string
  nameLabel: string
  onNameChange: (name: string) => void
  onColorChange: (color: string) => void
}) {
  const id = useId()
  const customColors = [...new Set([originalColor, color].map((hex) => hex.toUpperCase()))]
    .filter((hex) => !PROJECT_SWATCHES.some((swatch) => swatch.hex === hex))
  const swatches = [
    ...PROJECT_SWATCHES,
    ...customColors.map((hex) => ({ hex, cssVar: hex, label: t('tags.customColor', { hex }) })),
  ]

  return (
    <>
      <TextField
        id={`${id}-name`}
        label={nameLabel}
        value={name}
        maxLength={40}
        required
        onChange={(event) => onNameChange(event.target.value)}
      />
      <fieldset className="space-y-1">
        <legend className="text-[0.875rem] font-semibold">{t('tags.color')}</legend>
        <div className="flex flex-wrap gap-1">
          {swatches.map((swatch) => (
            <label key={swatch.hex} className="relative flex h-11 w-11 cursor-pointer items-center justify-center">
              <input
                type="radio"
                name={`${id}-color`}
                value={swatch.hex}
                checked={swatch.hex.toLowerCase() === color.toLowerCase()}
                onChange={() => onColorChange(swatch.hex)}
                className="peer sr-only"
              />
              <span className="sr-only">{swatch.label}</span>
              <span
                aria-hidden="true"
                className="grid h-7 w-7 place-items-center rounded-full border border-line peer-focus-visible:outline-2 peer-focus-visible:outline-offset-2 peer-focus-visible:outline-hema"
                style={{ backgroundColor: swatch.cssVar }}
              >
                {swatch.hex.toLowerCase() === color.toLowerCase() && (
                  <span className="grid h-5 w-5 place-items-center rounded-full bg-surface">
                    <Check className="h-3.5 w-3.5 text-ink" />
                  </span>
                )}
              </span>
            </label>
          ))}
        </div>
      </fieldset>
    </>
  )
}

function AddTagForm() {
  const [name, setName] = useState('')
  const [color, setColor] = useState(DEFAULT_PROJECT_COLOR)
  const createTag = useCreateTagMutation()

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!name.trim() || createTag.isPending) return
    createTag.mutate({ name: name.trim(), color }, {
      onSuccess: () => {
        setName('')
        setColor(DEFAULT_PROJECT_COLOR)
      },
    })
  }

  return (
    <form onSubmit={handleSubmit}>
      <fieldset className="space-y-3" disabled={createTag.isPending}>
        <TagFields
          name={name}
          color={color}
          nameLabel={t('tags.newName')}
          onNameChange={setName}
          onColorChange={setColor}
        />
        {createTag.error && <p role="alert" className="error">{tagSaveError(createTag.error)}</p>}
        <Button type="submit" disabled={!name.trim()}>
          {createTag.isPending ? t('capture.adding') : t('tags.add')}
        </Button>
      </fieldset>
    </form>
  )
}

function EditTagDialog({ initial, latest, onRefresh, onClose }: {
  initial: Tag
  latest?: Tag
  onRefresh: () => void
  onClose: () => void
}) {
  const [base, setBase] = useState(initial)
  const [nameDraft, setNameDraft] = useState<string>()
  const [colorDraft, setColorDraft] = useState<string>()
  const [conflict, setConflict] = useState<{ version: number; snapshot?: Tag } | null>(null)
  const updateTag = useUpdateTagMutation()
  // Keep the displayed server values and the retry version in the same snapshot.
  if (conflict && !conflict.snapshot && latest && latest.version >= conflict.version) {
    setConflict({ ...conflict, snapshot: latest })
  }
  const reviewed = conflict?.snapshot
  const name = nameDraft ?? base.name
  const color = colorDraft ?? base.color
  const canSave = Boolean(latest && name.trim() && (name.trim() !== base.name || color !== base.color))
  const error = updateTag.error
  const saveError = error && !(isConflict(error) && typeof error.problem.serverVersion === 'number')
    ? tagSaveError(error)
    : null

  function save(version: number) {
    if (!canSave || updateTag.isPending) return
    updateTag.mutate({
      id: base.id,
      version,
      patch: {
        name: name.trim() !== base.name ? name.trim() : undefined,
        color: color !== base.color ? color : undefined,
      },
    }, {
      onSuccess: onClose,
      onError: (error) => {
        if (isConflict(error) && typeof error.problem.serverVersion === 'number') {
          setConflict({ version: error.problem.serverVersion })
        }
      },
    })
  }

  function loadServer(snapshot: Tag) {
    setBase(snapshot)
    setNameDraft(undefined)
    setColorDraft(undefined)
    setConflict(null)
    updateTag.reset()
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!conflict) save(base.version)
  }

  return (
    <Dialog open title={t('tags.editTitle')} onClose={onClose}>
      <form onSubmit={handleSubmit}>
        <fieldset className="space-y-4" disabled={updateTag.isPending}>
          {conflict && (
            <RecordConflict
              onLoadServer={reviewed ? () => loadServer(reviewed) : undefined}
              onSaveDraft={reviewed && canSave ? () => save(reviewed.version) : undefined}
            >
              {reviewed ? (
                <div className="text-ink-soft">
                  <p className="font-semibold">{t('tags.serverVersion')}</p>
                  <TagLabel tag={reviewed} />
                  <span className="sr-only">{t('tags.colorShort')} {reviewed.color}</span>
                </div>
              ) : (
                <>
                  <p className="error">{t('tags.serverUnavailable')}</p>
                  <Button onClick={onRefresh}>{t('common.retry')}</Button>
                </>
              )}
            </RecordConflict>
          )}
          <TagFields
            name={name}
            color={color}
            originalColor={base.color}
            nameLabel={t('tags.name')}
            onNameChange={setNameDraft}
            onColorChange={setColorDraft}
          />
          {!latest && <p role="alert" className="error">{t('tags.gone')}</p>}
          {saveError && <p role="alert" className="error">{saveError}</p>}
          <div className="flex flex-wrap justify-end gap-2">
            <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
            <Button variant="primary" type="submit" disabled={!canSave || Boolean(conflict)}>
              {updateTag.isPending ? t('common.saving') : t('common.save')}
            </Button>
          </div>
        </fieldset>
      </form>
    </Dialog>
  )
}

function DeleteTagDialog({ initial, latest, onClose }: { initial: Tag; latest?: Tag; onClose: () => void }) {
  const deleteTag = useDeleteTagMutation()
  const [hasConflict, setHasConflict] = useState(false)
  const tag = hasConflict && latest ? latest : initial
  const error = isConflict(deleteTag.error)
    ? t('tags.deleteConflict')
    : deleteTag.error && getErrorMessage(deleteTag.error, t('tags.deleteFailed'))

  return (
    <Dialog open title={t('tags.deleteTitle')} onClose={onClose}>
      <div className="space-y-4">
        <p className="wrap-anywhere">{t('tags.deleteConfirm', { name: tag.name })}</p>
        {!latest && <p role="alert" className="error">{t('tags.gone')}</p>}
        {error && <p role="alert" className="error">{error}</p>}
        <div className="flex flex-wrap justify-end gap-2">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button
            variant="danger"
            disabled={!latest || deleteTag.isPending}
            onClick={() => deleteTag.mutate({ id: tag.id, version: tag.version }, {
              onSuccess: onClose,
              onError: (error) => {
                if (isConflict(error)) setHasConflict(true)
              },
            })}
          >
            {deleteTag.isPending ? t('common.deleting') : t('tags.confirmDelete')}
          </Button>
        </div>
      </div>
    </Dialog>
  )
}

export function TagsSection() {
  const tags = useTagsQuery()
  const [action, setAction] = useState<{ type: 'edit' | 'delete'; tag: Tag } | null>(null)
  const latest = tags.data?.find((tag) => tag.id === action?.tag.id)

  return (
    <section aria-labelledby="tag-settings-title" className="space-y-4 border-b border-line pb-8">
      <h2 id="tag-settings-title">{t('tags.title')}</h2>
      {tags.isPending && <p role="status" className="muted">{t('tags.loading')}</p>}
      {tags.isError && (
        <div className="space-y-2">
          <p role="alert" className="error">
            {getErrorMessage(tags.error, t('tags.loadFailed'))}
          </p>
          <Button onClick={() => { void tags.refetch() }}>{t('common.retry')}</Button>
        </div>
      )}
      {tags.data && tags.data.length > 0 && (
        <ul className="divide-y divide-line border-y border-line">
          {tags.data.map((tag) => (
            <li key={tag.id} className="flex items-center justify-between gap-3 py-2">
              <TagLabel tag={tag} />
              <div className="flex shrink-0 gap-1">
                <Button variant="ghost" className="min-w-11 px-2" aria-label={t('tags.editNamed', { name: tag.name })} onClick={() => setAction({ type: 'edit', tag })}>
                  <Pencil className="h-4 w-4" aria-hidden="true" />
                </Button>
                <Button variant="ghost" className="min-w-11 px-2 hover:text-danger" aria-label={t('tags.deleteNamed', { name: tag.name })} onClick={() => setAction({ type: 'delete', tag })}>
                  <Trash2 className="h-4 w-4" aria-hidden="true" />
                </Button>
              </div>
            </li>
          ))}
        </ul>
      )}
      <AddTagForm />
      {action?.type === 'edit' && (
        <EditTagDialog
          initial={action.tag}
          latest={latest}
          onRefresh={() => { void tags.refetch() }}
          onClose={() => setAction(null)}
        />
      )}
      {action?.type === 'delete' && <DeleteTagDialog initial={action.tag} latest={latest} onClose={() => setAction(null)} />}
    </section>
  )
}
