import { useEffect, useLayoutEffect, useRef, type RefObject } from 'react'

const TABBABLE_SELECTOR = [
  'a[href]',
  'area[href]',
  'button:not([disabled])',
  'input:not([disabled]):not([type="hidden"])',
  'select:not([disabled])',
  'textarea:not([disabled])',
  'summary',
  '[tabindex]:not([tabindex="-1"])',
  '[contenteditable="true"]',
].join(', ')

function isVisibleFocusable(element: HTMLElement): boolean {
  if (element.hasAttribute('disabled') || element.getAttribute('aria-hidden') === 'true') {
    return false
  }
  if (element.closest('[hidden], [inert]')) return false
  const style = window.getComputedStyle(element)
  if (style.display === 'none' || style.visibility === 'hidden') return false
  return true
}

function getTabbableElements(container: HTMLElement): HTMLElement[] {
  return Array.from(container.querySelectorAll<HTMLElement>(TABBABLE_SELECTOR)).filter(
    isVisibleFocusable,
  )
}

export function useModalDialog(
  open: boolean,
  onClose: () => void,
  dialogRef: RefObject<HTMLDialogElement | null>,
  bodyRef: RefObject<HTMLElement | null>,
  onEscape?: () => boolean,
) {
  const onCloseRef = useRef(onClose)
  const onEscapeRef = useRef(onEscape)
  useEffect(() => {
    onCloseRef.current = onClose
    onEscapeRef.current = onEscape
  }, [onClose, onEscape])

  useLayoutEffect(() => {
    if (!open) return
    const dialog = dialogRef.current
    if (!dialog) return

    const previousFocus = document.activeElement instanceof HTMLElement
      ? document.activeElement
      : null

    if (!dialog.open) {
      if (typeof dialog.showModal === 'function') {
        dialog.showModal()
      } else {
        dialog.setAttribute('open', '')
      }
    }

    // Always choose focus ourselves: showModal() already focused the first focusable element,
    // which is usually the header's close button, not the field the user wants to type in.
    const focusInitialElement = () => {
      const autoFocused = dialog.querySelector<HTMLElement>('[autofocus]')
      if (autoFocused && isVisibleFocusable(autoFocused)) {
        autoFocused.focus()
        return
      }
      const bodyTabbables = bodyRef.current ? getTabbableElements(bodyRef.current) : []
      if (bodyTabbables[0]) {
        bodyTabbables[0].focus()
        return
      }
      const dialogTabbables = getTabbableElements(dialog)
      if (dialogTabbables[0]) {
        dialogTabbables[0].focus()
        return
      }
      dialog.focus()
    }

    focusInitialElement()

    function handleKeyDown(event: KeyboardEvent) {
      const currentDialog = dialogRef.current
      if (!currentDialog) return

      if (event.key === 'Escape') {
        event.preventDefault()
        event.stopPropagation()
        if (!onEscapeRef.current?.()) onCloseRef.current()
        return
      }

      if (event.key !== 'Tab') return

      const tabbables = getTabbableElements(currentDialog)
      if (tabbables.length === 0) {
        event.preventDefault()
        currentDialog.focus()
        return
      }

      const first = tabbables[0]!
      const last = tabbables[tabbables.length - 1]!
      const active = document.activeElement instanceof HTMLElement ? document.activeElement : null

      if (!active || !currentDialog.contains(active)) {
        event.preventDefault()
        ;(event.shiftKey ? last : first).focus()
        return
      }

      if (event.shiftKey) {
        if (active === first || active === currentDialog) {
          event.preventDefault()
          last.focus()
        }
      } else if (active === last) {
        event.preventDefault()
        first.focus()
      }
    }

    function handleFocusIn(event: FocusEvent) {
      const currentDialog = dialogRef.current
      if (!currentDialog) return
      const target = event.target
      if (target instanceof Node && !currentDialog.contains(target)) {
        const tabbables = getTabbableElements(currentDialog)
        ;(tabbables[0] ?? currentDialog).focus()
      }
    }

    window.addEventListener('keydown', handleKeyDown, true)
    document.addEventListener('focusin', handleFocusIn)

    return () => {
      window.removeEventListener('keydown', handleKeyDown, true)
      document.removeEventListener('focusin', handleFocusIn)

      if (dialog.open) {
        if (typeof dialog.close === 'function') {
          dialog.close()
        } else {
          dialog.removeAttribute('open')
        }
      }

      if (previousFocus && previousFocus.isConnected) {
        previousFocus.focus()
      }
    }
  }, [open, dialogRef, bodyRef])
}
