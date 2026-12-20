type ShortcutKeyEvent = Pick<KeyboardEvent, 'key' | 'metaKey' | 'ctrlKey' | 'altKey' | 'shiftKey'>

export function isMacPlatform(): boolean {
  if (typeof navigator === 'undefined') return false
  return /Mac|iPhone|iPad/i.test(navigator.platform || navigator.userAgent)
}

/** Cmd+, on macOS and Ctrl+, elsewhere: the usual "open settings" shortcut. */
export function isSettingsShortcut(event: ShortcutKeyEvent, mac: boolean): boolean {
  if (event.key !== ',' || event.altKey || event.shiftKey) return false
  return mac ? event.metaKey && !event.ctrlKey : event.ctrlKey && !event.metaKey
}
