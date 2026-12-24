import type { Project, Tag } from '../api/phase1'
import { fold } from '../lib/fold'

// `#tag` and `@project` in the quick add line (design §2.4). A marker counts only at the start of
// a word and only when it names something that exists; anything else stays in the title.

export interface QuickAddLabels {
  projects: readonly Project[]
  tags: readonly Tag[]
}

export interface QuickAddMarker {
  kind: 'project' | 'tag'
  id: string
  start: number
  end: number
}

export interface ParsedQuickAdd {
  title: string
  projectId: string | undefined
  tagIds: string[]
  markers: QuickAddMarker[]
}

export interface QuickAddSuggestions {
  kind: 'project' | 'tag'
  /** The part of the text a chosen suggestion replaces. */
  start: number
  end: number
  options: readonly (Project | Tag)[]
}

const MAX_SUGGESTIONS = 6

function isMarkerAt(text: string, index: number): boolean {
  return (text[index] === '#' || text[index] === '@')
    && (index === 0 || /\s/.test(text[index - 1]!))
}

function isBoundary(text: string, index: number): boolean {
  return index >= text.length || /\s/.test(text[index]!)
}

/** Longest name written at `start`; on equal length, the one with the same letter case wins. */
function matchName<T extends { name: string }>(
  text: string,
  start: number,
  items: readonly T[],
): { item: T; end: number } | null {
  let best: { item: T; end: number; exact: boolean } | null = null
  for (const item of items) {
    const name = item.name.normalize('NFC').trim()
    const end = start + name.length
    if (!name || !isBoundary(text, end)) continue
    const written = text.slice(start, end)
    if (fold(written) !== fold(name)) continue
    const exact = written === name
    if (!best || end > best.end || (end === best.end && exact && !best.exact)) {
      best = { item, end, exact }
    }
  }
  return best
}

export function parseQuickAdd(input: string, labels: QuickAddLabels): ParsedQuickAdd {
  const text = input.normalize('NFC')
  const projects = labels.projects.filter((project) => !project.archived)
  const markers: QuickAddMarker[] = []
  const kept: string[] = []
  const tagIds: string[] = []
  let projectId: string | undefined
  let keptFrom = 0

  let index = 0
  while (index < text.length) {
    if (isMarkerAt(text, index)) {
      const kind = text[index] === '#' ? 'tag' : 'project'
      // A task has one project: a second @project stays in the title.
      const match = kind === 'tag'
        ? matchName(text, index + 1, labels.tags)
        : projectId === undefined ? matchName(text, index + 1, projects) : null
      if (match) {
        const { id } = match.item
        if (kind === 'project') projectId = id
        else if (!tagIds.includes(id)) tagIds.push(id)
        markers.push({ kind, id, start: index, end: match.end })
        kept.push(text.slice(keptFrom, index).trim())
        keptFrom = match.end
        index = match.end
        continue
      }
    }
    index += 1
  }
  kept.push(text.slice(keptFrom).trim())

  return { title: kept.filter(Boolean).join(' '), projectId, tagIds, markers }
}

/** Names that complete the marker the caret is in, or null when there is nothing to complete. */
export function suggestQuickAdd(
  text: string,
  caret: number,
  labels: QuickAddLabels,
): QuickAddSuggestions | null {
  let start = caret - 1
  while (start >= 0 && !isMarkerAt(text, start)) start -= 1
  if (start < 0) return null

  const kind = text[start] === '#' ? 'tag' : 'project'
  const parsed = parseQuickAdd(text, labels)
  // Already names something: Enter should save, unless more letters are on their way to a longer
  // name ("@Yüksek lisans t" towards "Yüksek lisans tezi").
  const named = parsed.markers.find((marker) => marker.start === start)
  if (named && text.slice(0, caret).trimEnd().length <= named.end) return null
  // The task already has its project from another marker.
  if (kind === 'project' && !named && parsed.projectId !== undefined) return null

  const query = fold(text.slice(start + 1, caret))
  const items: readonly (Project | Tag)[] = kind === 'tag'
    ? labels.tags
    : labels.projects.filter((project) => !project.archived)
  const options = items
    .filter((item) => {
      const name = fold(item.name.trim())
      return name.startsWith(query) || (query !== '' && name.includes(` ${query}`))
    })
    .slice(0, MAX_SUGGESTIONS)
  if (options.length === 0) return null

  // Replace the rest of the word under the caret too.
  let end = caret
  while (!isBoundary(text, end)) end += 1
  return { kind, start, end, options }
}

/** Puts the chosen name into the text; returns the new text and where the caret goes. */
export function applySuggestion(
  text: string,
  suggestions: QuickAddSuggestions,
  name: string,
): { text: string; caret: number } {
  const marker = suggestions.kind === 'tag' ? '#' : '@'
  const before = `${text.slice(0, suggestions.start)}${marker}${name.trim()} `
  return { text: before + text.slice(suggestions.end).trimStart(), caret: before.length }
}
