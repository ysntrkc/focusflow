import type { ReactNode } from 'react'

export interface PageHeaderProps {
  title: ReactNode
  /** One line of context under the title, such as the date and a count. */
  meta?: ReactNode
  /** The page's primary action, placed on the right. */
  actions?: ReactNode
  titleId?: string
}

export function PageHeader({ title, meta, actions, titleId }: PageHeaderProps) {
  return (
    <header className="flex flex-wrap items-end justify-between gap-4">
      <div className="flex min-w-0 flex-col gap-1">
        <h1 id={titleId} className="text-[1.625rem] leading-8 font-bold tracking-[-0.01em]">
          {title}
        </h1>
        {meta ? <p className="text-[0.875rem] text-ink-soft">{meta}</p> : null}
      </div>
      {actions ? <div className="flex items-center gap-2">{actions}</div> : null}
    </header>
  )
}
