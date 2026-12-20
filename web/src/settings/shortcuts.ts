import { t } from '../i18n'
export const INVALID_SHORTCUT_MESSAGE =
  t('desktop.shortcutInvalid')

const MODIFIER_KEYS = new Set(['Control', 'Shift', 'Alt', 'Meta', 'AltGraph'])

export type RecordedShortcutResult =
  | { kind: 'cancel' }
  | { kind: 'ignore' }
  | { kind: 'invalid'; error: string }
  | { kind: 'valid'; accelerator: string }

function extractAllowedKey(event: Pick<KeyboardEvent, 'code' | 'key'>): string | null {
  const code = event.code || ''
  const keyMatch = /^Key([A-Z])$/.exec(code)
  if (keyMatch?.[1]) return keyMatch[1]

  const digitMatch = /^Digit([0-9])$/.exec(code)
  if (digitMatch?.[1]) return digitMatch[1]

  const fnCodeMatch = /^(F(?:[1-9]|1[0-2]))$/.exec(code)
  if (fnCodeMatch?.[1]) return fnCodeMatch[1]

  if (!code) {
    const key = event.key || ''
    if (/^[a-zA-Z]$/.test(key)) return key.toUpperCase()
    if (/^[0-9]$/.test(key)) return key
    const fnKeyMatch = /^F([1-9]|1[0-2])$/i.exec(key)
    if (fnKeyMatch?.[1]) return `F${fnKeyMatch[1]}`
  }

  return null
}

export function recordShortcutKeyEvent(
  event: Pick<KeyboardEvent, 'key' | 'code' | 'ctrlKey' | 'altKey' | 'shiftKey' | 'metaKey'>,
): RecordedShortcutResult {
  if (event.key === 'Escape' || event.code === 'Escape') {
    return { kind: 'cancel' }
  }

  if (MODIFIER_KEYS.has(event.key)) {
    return { kind: 'ignore' }
  }

  const modifiers: string[] = []
  if (event.ctrlKey) modifiers.push('Control')
  if (event.metaKey) modifiers.push('Super')
  if (event.altKey) modifiers.push('Alt')
  if (event.shiftKey) modifiers.push('Shift')

  const mainKey = extractAllowedKey(event)
  if (modifiers.length < 2 || !mainKey) {
    return { kind: 'invalid', error: INVALID_SHORTCUT_MESSAGE }
  }

  return { kind: 'valid', accelerator: [...modifiers, mainKey].join('+') }
}

function isMacPlatform(): boolean {
  if (typeof navigator === 'undefined') return false
  return /Mac|iPhone|iPad/i.test(navigator.platform || navigator.userAgent)
}

export function formatShortcutDisplay(accelerator: string): string {
  const mac = isMacPlatform()
  const parts = accelerator.split('+').map((part) => part.trim()).filter(Boolean)
  const formatted = parts.map((part) => {
    const lower = part.toLowerCase()
    if (lower === 'commandorcontrol' || lower === 'cmdorctrl') {
      return mac ? '⌘' : 'Ctrl'
    }
    if (lower === 'command' || lower === 'cmd' || lower === 'super' || lower === 'meta') {
      return mac ? '⌘' : 'Win'
    }
    if (lower === 'control' || lower === 'ctrl') {
      return mac ? '⌃' : 'Ctrl'
    }
    if (lower === 'alt' || lower === 'option') {
      return mac ? '⌥' : 'Alt'
    }
    if (lower === 'shift') {
      return mac ? '⇧' : 'Shift'
    }
    if (/^Key[A-Z]$/.test(part)) return part.slice(3)
    if (/^Digit[0-9]$/.test(part)) return part.slice(5)
    return part.toUpperCase()
  })

  return mac ? formatted.join('') : formatted.join('+')
}

export function formatShortcutSaveError(error: unknown): string {
  const raw =
    typeof error === 'string'
      ? error.trim()
      : error instanceof Error
        ? error.message.trim()
        : ''

  if (!raw) return t('desktop.shortcutSaveFailed')
  if (
    /already registered|in use|reserved/i.test(raw)
    && !raw.includes('başka bir uygulamada')
    && !raw.includes('another app')
  ) {
    return t('desktop.shortcutInUse')
  }
  return raw
}
