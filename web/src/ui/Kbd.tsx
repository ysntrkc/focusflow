import type { ComponentPropsWithRef } from 'react'

/** A keyboard shortcut label, such as N or ⌘K. */
export function Kbd({ className = '', ...props }: ComponentPropsWithRef<'kbd'>) {
  return <kbd className={`kbd${className ? ` ${className}` : ''}`} {...props} />
}
