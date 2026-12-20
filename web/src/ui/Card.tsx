import type { HTMLAttributes } from 'react'

export interface CardProps extends HTMLAttributes<HTMLElement> {
  as?: 'div' | 'section' | 'article' | 'aside'
  padded?: boolean
}

/** A raised surface: 12 px corners, a hairline border and, in the light theme, a faint shadow. */
export function Card({ as: Element = 'div', padded = true, className = '', ...props }: CardProps) {
  return (
    <Element
      className={`card${padded ? ' p-5' : ''}${className ? ` ${className}` : ''}`}
      {...props}
    />
  )
}
