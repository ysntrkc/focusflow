import type { ComponentPropsWithRef } from 'react'

export interface TextFieldProps extends ComponentPropsWithRef<'input'> {
  id: string
  label: string
  hint?: string
  error?: string
  hideLabel?: boolean
}

export function TextField({
  id,
  label,
  hint,
  error,
  hideLabel = false,
  className = '',
  ...props
}: TextFieldProps) {
  const hintId = hint ? `${id}-hint` : undefined
  const errorId = error ? `${id}-error` : undefined
  const describedBy = [hintId, errorId].filter(Boolean).join(' ') || undefined

  return (
    <div className={className}>
      <label htmlFor={id} className={hideLabel ? 'sr-only' : undefined}>
        {label}
      </label>
      <input
        id={id}
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy}
        {...props}
      />
      {hint && <p className="muted mt-1" id={hintId}>{hint}</p>}
      {error && <p className="error mt-1" id={errorId}>{error}</p>}
    </div>
  )
}
