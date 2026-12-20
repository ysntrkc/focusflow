import { useEffect, useState } from 'react'
import { getShortcutError, isNativeApp, onShortcutError } from './index'

let initialized = false
let shortcutErrorMessage: string | null = null
let dismissed = false
let unlisten: (() => void) | null = null
const listeners = new Set<() => void>()

function emit() {
  for (const listener of listeners) {
    listener()
  }
}

function recordError(message: string) {
  if (dismissed || shortcutErrorMessage !== null) return
  shortcutErrorMessage = message
  emit()
}

export function initShortcutErrorMonitor(): void {
  if (initialized || !isNativeApp()) return
  initialized = true
  unlisten = onShortcutError((message) => {
    recordError(message)
  })
  void getShortcutError()
    .then((message) => {
      if (message) recordError(message)
    })
    .catch(() => undefined)
}

export function dismissShortcutError(): void {
  if (dismissed && shortcutErrorMessage === null) return
  dismissed = true
  shortcutErrorMessage = null
  emit()
}

export function resetShortcutErrorMonitor(): void {
  unlisten?.()
  unlisten = null
  initialized = false
  shortcutErrorMessage = null
  dismissed = false
  listeners.clear()
}

export function useShortcutErrorOnce(): {
  error: string | null
  dismiss: () => void
} {
  const [error, setError] = useState<string | null>(() => (dismissed ? null : shortcutErrorMessage))

  useEffect(() => {
    initShortcutErrorMonitor()
    const sync = () => {
      setError(dismissed ? null : shortcutErrorMessage)
    }
    sync()
    listeners.add(sync)
    return () => {
      listeners.delete(sync)
      // Once displayed in Ayarlar and the user leaves the page, do not show it again.
      if (shortcutErrorMessage !== null && !dismissed) {
        dismissShortcutError()
      }
    }
  }, [])

  return { error, dismiss: dismissShortcutError }
}
