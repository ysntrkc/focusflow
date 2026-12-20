import { useSyncExternalStore } from 'react'

/** Per-device choice: keep the "Now" panel on every desktop page instead of Today only. */
export const NOW_PANEL_EVERYWHERE_KEY = 'focusflow.nowPanelEverywhere'

const listeners = new Set<() => void>()

function read(): boolean {
  try {
    return window.localStorage.getItem(NOW_PANEL_EVERYWHERE_KEY) === 'true'
  } catch {
    return false
  }
}

export function setNowPanelEverywhere(value: boolean): void {
  try {
    if (value) {
      window.localStorage.setItem(NOW_PANEL_EVERYWHERE_KEY, 'true')
    } else {
      window.localStorage.removeItem(NOW_PANEL_EVERYWHERE_KEY)
    }
  } catch {
    // Storage can be unavailable; the choice then lasts for this page only.
  }
  listeners.forEach((listener) => listener())
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener)
  const onStorage = (event: StorageEvent) => {
    if (event.key === NOW_PANEL_EVERYWHERE_KEY) listener()
  }
  window.addEventListener('storage', onStorage)
  return () => {
    listeners.delete(listener)
    window.removeEventListener('storage', onStorage)
  }
}

export function useNowPanelEverywhere(): boolean {
  return useSyncExternalStore(subscribe, read, () => false)
}

/** Whether the desktop "Now" panel shows on this path (never on the Focus page). */
export function nowPanelVisible(pathname: string, everywhere: boolean): boolean {
  if (pathname === '/focus') return false
  return everywhere || pathname === '/'
}
