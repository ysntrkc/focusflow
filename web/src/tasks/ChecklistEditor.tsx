import { Trash2 } from 'lucide-react'
import { useRef } from 'react'
import type { ChecklistItem } from '../api/phase1'
import { uuidv7 } from '../lib/uuidv7'
import { Button } from '../ui/Button'
import { TextField } from '../ui/TextField'
import { t } from '../i18n'

export const MAX_CHECKLIST_ITEMS = 50
const MAX_TEXT_LENGTH = 200

export function ChecklistEditor({ items, onChange, newText, onNewTextChange }: {
  items: ChecklistItem[]
  onChange: (items: ChecklistItem[]) => void
  newText: string
  onNewTextChange: (text: string) => void
}) {
  const itemInputs = useRef(new Map<string, HTMLInputElement>())
  const newItemInput = useRef<HTMLInputElement>(null)
  const isFull = items.length >= MAX_CHECKLIST_ITEMS

  function addItem() {
    const text = newText.trim()
    if (!text || isFull) return
    onChange([...items, { id: uuidv7(), text, done: false }])
    onNewTextChange('')
  }

  function updateItem(id: string, patch: Partial<Pick<ChecklistItem, 'text' | 'done'>>) {
    onChange(items.map((item) => item.id === id ? { ...item, ...patch } : item))
  }

  function removeItem(id: string, index: number) {
    const neighbor = items[index + 1] ?? items[index - 1]
    const input = neighbor ? itemInputs.current.get(neighbor.id) : newItemInput.current
    input?.focus()
    onChange(items.filter((item) => item.id !== id))
  }

  return (
    <fieldset className="space-y-2 border-t border-line pt-2">
      <legend className="text-[0.875rem] font-semibold">{t('task.field.checklist')}</legend>
      {items.length > 0 && (
        <ul className="divide-y divide-line border-b border-line">
          {items.map((item, index) => (
            <li key={item.id} className="flex items-center gap-2 py-1">
              <label className="flex min-h-11 min-w-11 shrink-0 cursor-pointer items-center justify-center">
                <input
                  type="checkbox"
                  checked={item.done}
                  onChange={(event) => updateItem(item.id, { done: event.target.checked })}
                  className="h-5 w-5"
                />
                <span className="sr-only">{t('checklist.itemDone', { item: item.text.trim() || t('checklist.item', { n: index + 1 }) })}</span>
              </label>
              <TextField
                ref={(input) => {
                  if (input) itemInputs.current.set(item.id, input)
                  else itemInputs.current.delete(item.id)
                }}
                id={`checklist-${item.id}`}
                label={t('checklist.item', { n: index + 1 })}
                hideLabel
                className="min-w-0 flex-1"
                value={item.text}
                maxLength={MAX_TEXT_LENGTH}
                required
                onChange={(event) => updateItem(item.id, { text: event.target.value })}
                onKeyDown={(event) => {
                  if (event.key === 'Enter' && !event.nativeEvent.isComposing) event.preventDefault()
                }}
              />
              <Button
                variant="ghost"
                aria-label={t('checklist.deleteItem', { item: item.text.trim() || t('checklist.item', { n: index + 1 }) })}
                className="min-w-11 shrink-0 px-2 text-danger"
                onClick={() => removeItem(item.id, index)}
              >
                <Trash2 className="h-4 w-4" aria-hidden="true" />
              </Button>
            </li>
          ))}
        </ul>
      )}
      <div className="flex items-end gap-2">
        <TextField
          ref={newItemInput}
          id="checklist-new-item"
          label={t('checklist.newItem')}
          className="min-w-0 flex-1"
          value={newText}
          maxLength={MAX_TEXT_LENGTH}
          disabled={isFull}
          onChange={(event) => onNewTextChange(event.target.value)}
          onKeyDown={(event) => {
            if (event.key === 'Enter' && !event.nativeEvent.isComposing) {
              event.preventDefault()
              addItem()
            }
          }}
        />
        <Button onClick={addItem} disabled={isFull || !newText.trim()}>{t('common.add')}</Button>
      </div>
      {isFull && <p className="muted">{t('checklist.full')}</p>}
    </fieldset>
  )
}
