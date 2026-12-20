import { useCallback, useEffect, useRef, useState } from 'react'
import { writeClipboardText } from '../native'

export function useCopy(resetAfterMs = 2500) {
  const [copied, setCopied] = useState(false)
  const [copyError, setCopyError] = useState(false)
  const timerRef = useRef<number | undefined>(undefined)

  const clearTimer = useCallback(() => {
    if (timerRef.current !== undefined) {
      window.clearTimeout(timerRef.current)
      timerRef.current = undefined
    }
  }, [])

  useEffect(() => clearTimer, [clearTimer])

  const reset = useCallback(() => {
    clearTimer()
    setCopied(false)
    setCopyError(false)
  }, [clearTimer])

  const copy = useCallback(async (text: string) => {
    clearTimer()
    setCopyError(false)
    try {
      await writeClipboardText(text)
      setCopied(true)
      timerRef.current = window.setTimeout(() => {
        setCopied(false)
        timerRef.current = undefined
      }, resetAfterMs)
    } catch {
      setCopied(false)
      setCopyError(true)
    }
  }, [clearTimer, resetAfterMs])

  return { copied, copyError, copy, reset }
}
