import { useCallback, useEffect, useRef, useState } from 'react'
import { isNativeApp, onWindowFullscreenChange, setWindowFullscreen } from '../native'

/**
 * Fullscreen focus mode: an overlay that covers the page, plus true OS fullscreen where the
 * platform gives it (the Tauri window on desktop, the Fullscreen API in a browser). Leaving OS
 * fullscreen by other means (Esc in a browser, the green button on macOS) also closes the overlay.
 */
export function useFocusFullscreen() {
  const [open, setOpen] = useState(false)
  // True while we asked the system for fullscreen and have not released it yet.
  const systemRef = useRef(false)
  // True once the system confirmed fullscreen, so a "not fullscreen" seen while entering is ignored.
  const confirmedRef = useRef(false)
  // Bumped on every enter and release, so a request that settles after the user left is undone.
  const requestRef = useRef(0)

  const releaseSystem = useCallback(() => {
    requestRef.current += 1
    if (!systemRef.current) return
    systemRef.current = false
    confirmedRef.current = false
    if (isNativeApp()) {
      void setWindowFullscreen(false).catch(() => undefined)
    } else if (document.fullscreenElement) {
      void document.exitFullscreen().catch(() => undefined)
    }
  }, [])

  const exit = useCallback(() => {
    setOpen(false)
    releaseSystem()
  }, [releaseSystem])

  const enter = useCallback(() => {
    setOpen(true)
    confirmedRef.current = false
    requestRef.current += 1
    const request = requestRef.current
    const cancelled = () => request !== requestRef.current

    if (isNativeApp()) {
      systemRef.current = true
      void setWindowFullscreen(true)
        .then(() => {
          if (cancelled()) void setWindowFullscreen(false).catch(() => undefined)
        })
        .catch(() => {
          if (!cancelled()) systemRef.current = false
        })
      return
    }
    const root = document.documentElement
    if (typeof root.requestFullscreen === 'function' && !document.fullscreenElement) {
      systemRef.current = true
      // Must run inside the click that asked for it, so it is called here and not in an effect.
      void root.requestFullscreen()
        .then(() => {
          if (cancelled()) {
            if (document.fullscreenElement) void document.exitFullscreen().catch(() => undefined)
          } else if (systemRef.current && document.fullscreenElement) {
            confirmedRef.current = true
          }
        })
        .catch(() => {
          if (!cancelled()) systemRef.current = false
        })
    }
  }, [])

  useEffect(() => {
    if (!open) return

    function handleSystemChange(fullscreen: boolean) {
      if (!systemRef.current) return
      if (fullscreen) {
        confirmedRef.current = true
        return
      }
      if (!confirmedRef.current) return
      systemRef.current = false
      confirmedRef.current = false
      setOpen(false)
    }

    const onDocumentChange = () => handleSystemChange(Boolean(document.fullscreenElement))
    document.addEventListener('fullscreenchange', onDocumentChange)
    const unlisten = onWindowFullscreenChange(handleSystemChange)
    return () => {
      document.removeEventListener('fullscreenchange', onDocumentChange)
      unlisten()
    }
  }, [open])

  // Leaving the page must not leave the window stuck in fullscreen.
  useEffect(() => releaseSystem, [releaseSystem])

  return { open, enter, exit }
}
