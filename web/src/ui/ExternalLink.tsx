import type { AnchorHTMLAttributes, MouseEvent } from 'react'
import { isNativeApp, openExternalUrl } from '../native'

export function ExternalAnchor({
  href,
  onClick,
  target = '_blank',
  rel = 'noopener noreferrer',
  ...props
}: AnchorHTMLAttributes<HTMLAnchorElement> & { href: string }) {
  function handleClick(event: MouseEvent<HTMLAnchorElement>) {
    onClick?.(event)
    if (event.defaultPrevented) return
    if (isNativeApp()) {
      event.preventDefault()
      void openExternalUrl(href).catch(() => undefined)
    }
  }

  return <a href={href} target={target} rel={rel} onClick={handleClick} {...props} />
}
