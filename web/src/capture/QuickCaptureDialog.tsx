import { useQueryClient } from '@tanstack/react-query'
import { useId, useLayoutEffect, useRef, useState, type FormEvent, type KeyboardEvent, type RefObject } from 'react'
import { flushSync } from 'react-dom'
import { getErrorMessage } from '../api/client'
import { createTask, listProjects, listTags } from '../api/phase1'
import { queryKeys, useProjectsQuery, useTagsQuery } from '../api/queries'
import { useAuth } from '../auth/AuthProvider'
import { uuidv7 } from '../lib/uuidv7'
import { useNotice } from '../shell/NoticeContext'
import { TagLabel } from '../tasks/TagChip'
import { TaskLabels } from '../tasks/TaskLabels'
import { Button } from '../ui/Button'
import { Dialog } from '../ui/Dialog'
import {
  CAPTURE_STORAGE_ERROR_MESSAGE,
  CaptureStorageError,
  enqueueCapture,
  isNetworkFailure,
  isRejectedLabel,
} from './captureQueue'
import {
  applySuggestion,
  parseQuickAdd,
  suggestQuickAdd,
  type ParsedQuickAdd,
  type QuickAddLabels,
} from './quickAddSyntax'
import { t } from '../i18n'

export const OFFLINE_CAPTURE_NOTICE = t('capture.offlineNotice')

export interface QuickCaptureDialogProps {
  open: boolean
  onClose: () => void
}

export function QuickCaptureDialog({ open, onClose }: QuickCaptureDialogProps) {
  const closeSuggestionsRef = useRef<(() => void) | null>(null)

  /** With suggestions open, Escape closes them and leaves the dialog. */
  function handleEscape(): boolean {
    if (!closeSuggestionsRef.current) return false
    closeSuggestionsRef.current()
    return true
  }

  return (
    <Dialog open={open} title={t('shell.addToInbox')} onClose={onClose} onEscape={handleEscape}>
      <QuickCaptureForm onClose={onClose} closeSuggestionsRef={closeSuggestionsRef} />
    </Dialog>
  )
}

/** Mounted only while the dialog is open, so each capture starts empty with fresh names. */
function QuickCaptureForm({ onClose, closeSuggestionsRef }: {
  onClose: () => void
  /** Set while the suggestion list is open. */
  closeSuggestionsRef: RefObject<(() => void) | null>
}) {
  const queryClient = useQueryClient()
  const { user } = useAuth()
  const { showNotice } = useNotice()
  const projects = useProjectsQuery()
  const tags = useTagsQuery()
  const inputRef = useRef<HTMLInputElement>(null)
  const listId = useId()
  const [text, setText] = useState('')
  const [caret, setCaret] = useState(0)
  const [active, setActive] = useState(0)
  const [suggestionsClosed, setSuggestionsClosed] = useState(false)
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')

  const labels: QuickAddLabels = { projects: projects.data ?? [], tags: tags.data ?? [] }
  const parsed = parseQuickAdd(text, labels)
  const project = labels.projects.find((item) => item.id === parsed.projectId)
  const chosenTags = labels.tags.filter((tag) => parsed.tagIds.includes(tag.id))
  const suggestions = suggestionsClosed || pending ? null : suggestQuickAdd(text, caret, labels)
  const activeIndex = suggestions ? Math.min(active, suggestions.options.length - 1) : -1

  const suggestionsOpen = suggestions !== null
  useLayoutEffect(() => {
    closeSuggestionsRef.current = suggestionsOpen ? () => setSuggestionsClosed(true) : null
    return () => { closeSuggestionsRef.current = null }
  }, [suggestionsOpen, closeSuggestionsRef])

  function syncCaret(input: HTMLInputElement) {
    setCaret(input.selectionStart ?? input.value.length)
  }

  function choose(index: number) {
    const option = suggestions?.options[index]
    const input = inputRef.current
    if (!suggestions || !option || !input) return
    const next = applySuggestion(text, suggestions, option.name)
    flushSync(() => {
      setText(next.text)
      setCaret(next.caret)
      setActive(0)
    })
    input.focus()
    input.setSelectionRange(next.caret, next.caret)
  }

  function handleKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (!suggestions || event.nativeEvent.isComposing) return
    const count = suggestions.options.length
    if (event.key === 'ArrowDown') {
      event.preventDefault()
      setActive((activeIndex + 1) % count)
    } else if (event.key === 'ArrowUp') {
      event.preventDefault()
      setActive((activeIndex - 1 + count) % count)
    } else if (event.key === 'Enter' || (event.key === 'Tab' && !event.shiftKey)) {
      event.preventDefault()
      choose(activeIndex)
    }
  }

  /** Names may still be loading when a fast typist saves; a marker is worth one more request. */
  async function parseForSave(): Promise<ParsedQuickAdd> {
    if ((projects.data && tags.data) || !/(^|\s)[#@]\S/.test(text)) return parsed
    const [loadedProjects, loadedTags] = await Promise.all([
      projects.data ?? listProjects().catch(() => []),
      tags.data ?? listTags().catch(() => []),
    ])
    return parseQuickAdd(text, { projects: loadedProjects, tags: loadedTags })
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!parsed.title || pending) return

    const id = uuidv7()
    const typed = text.trim()
    setPending(true)
    setError('')

    const { title, projectId, tagIds: ids } = await parseForSave()
    const tagIds = ids.length > 0 ? ids : undefined
    const labelled = projectId !== undefined || tagIds !== undefined

    try {
      // Only markers were typed and their names arrived just now: keep the line as the title.
      await createTask({ id, title: title || typed, status: 'INBOX', projectId, tagIds })
      void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
      onClose()
    } catch (err) {
      if (isNetworkFailure(err)) {
        if (!user) {
          setError(t('capture.signedOut'))
          return
        }
        try {
          enqueueCapture(user.id, {
            id,
            title: title || typed,
            createdAt: new Date().toISOString(),
            ...(labelled ? { projectId, tagIds, text: typed } : {}),
          })
          showNotice(OFFLINE_CAPTURE_NOTICE)
          onClose()
        } catch (storageErr) {
          setError(
            storageErr instanceof CaptureStorageError
              ? storageErr.message
              : CAPTURE_STORAGE_ERROR_MESSAGE,
          )
        }
      } else {
        if (labelled && isRejectedLabel(err)) {
          // Deleted elsewhere: with fresh names the marker turns back into plain text.
          void queryClient.invalidateQueries({ queryKey: queryKeys.projects })
          void queryClient.invalidateQueries({ queryKey: queryKeys.tags })
        }
        setError(getErrorMessage(err, t('capture.failed')))
      }
    } finally {
      setPending(false)
    }
  }

  return (
    <form
      className="space-y-4"
      onSubmit={(event) => { void submit(event) }}
      aria-describedby={error ? 'quick-capture-error' : undefined}
    >
      <div className="relative">
        <label htmlFor="quick-capture-title" className="sr-only">
          {t('capture.titleLabel')}
        </label>
        <input
          ref={inputRef}
          id="quick-capture-title"
          name="title"
          type="text"
          autoFocus
          role="combobox"
          aria-autocomplete="list"
          aria-expanded={suggestions !== null}
          aria-controls={suggestions ? listId : undefined}
          aria-activedescendant={suggestions ? `${listId}-${activeIndex}` : undefined}
          aria-describedby="quick-capture-hint"
          value={text}
          onChange={(event) => {
            setText(event.target.value)
            syncCaret(event.target)
            setActive(0)
            setSuggestionsClosed(false)
          }}
          onSelect={(event) => syncCaret(event.currentTarget)}
          onKeyDown={handleKeyDown}
          onBlur={() => setSuggestionsClosed(true)}
          placeholder={t('capture.placeholder')}
          autoComplete="off"
          required
        />
        {suggestions && (
          <ul
            id={listId}
            role="listbox"
            aria-label={suggestions.kind === 'tag' ? t('capture.tagSuggestions') : t('capture.projectSuggestions')}
            className="absolute inset-x-0 top-full z-20 mt-1 rounded-[8px] border border-line bg-surface p-1 shadow-md"
          >
            {suggestions.options.map((option, index) => (
              <li
                key={option.id}
                id={`${listId}-${index}`}
                role="option"
                aria-selected={index === activeIndex}
                onMouseMove={() => setActive(index)}
                onMouseDown={(event) => event.preventDefault()}
                onClick={() => choose(index)}
                className={`flex min-h-11 cursor-pointer items-center rounded-[8px] px-3 lg:min-h-9 ${
                  index === activeIndex ? 'bg-hema-soft text-hema' : 'text-ink'
                }`}
              >
                <TagLabel tag={option} />
              </li>
            ))}
          </ul>
        )}
      </div>
      <div className="min-h-6">
        <p id="quick-capture-hint" className={project || chosenTags.length > 0 ? 'sr-only' : 'muted'}>
          {t('capture.hint')}
        </p>
        <TaskLabels label={t('capture.labels')} project={project} tags={chosenTags} />
      </div>
      {error && (
        <p id="quick-capture-error" role="alert" className="error">
          {error}
        </p>
      )}
      <div className="flex flex-wrap items-center justify-end gap-2">
        <Button variant="ghost" onClick={onClose} disabled={pending}>
          {t('common.cancel')}
        </Button>
        <Button variant="primary" type="submit" disabled={pending || !parsed.title}>
          {pending ? t('capture.adding') : t('shell.addToInbox')}
        </Button>
      </div>
    </form>
  )
}
