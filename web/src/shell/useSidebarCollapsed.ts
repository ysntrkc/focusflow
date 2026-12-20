import { useCallback, useState } from 'react'

export const SIDEBAR_COLLAPSED_STORAGE_KEY = 'focusflow.sidebarCollapsed'

function readCollapsed(): boolean {
  try {
    return window.localStorage.getItem(SIDEBAR_COLLAPSED_STORAGE_KEY) === 'true'
  } catch {
    return false
  }
}

function writeCollapsed(collapsed: boolean) {
  try {
    if (collapsed) {
      window.localStorage.setItem(SIDEBAR_COLLAPSED_STORAGE_KEY, 'true')
    } else {
      window.localStorage.removeItem(SIDEBAR_COLLAPSED_STORAGE_KEY)
    }
  } catch {
    // Storage may be unavailable (private mode); the choice then lasts for this page only.
  }
}

/** Desktop rail state, remembered per device. */
export function useSidebarCollapsed(): [boolean, () => void] {
  const [collapsed, setCollapsed] = useState(readCollapsed)

  const toggle = useCallback(() => {
    setCollapsed((current) => {
      const next = !current
      writeCollapsed(next)
      return next
    })
  }, [])

  return [collapsed, toggle]
}
