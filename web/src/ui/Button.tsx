import type { ComponentPropsWithRef } from 'react'

type Variant = 'primary' | 'secondary' | 'ghost' | 'danger'

export interface ButtonProps extends ComponentPropsWithRef<'button'> {
  variant?: Variant
}

const variantClasses: Record<Variant, string> = {
  primary: 'button button-primary',
  secondary: 'button',
  ghost: 'button button-ghost',
  danger: 'button button-danger',
}

export function Button({
  variant = 'secondary',
  type = 'button',
  className = '',
  ...props
}: ButtonProps) {
  return (
    <button
      type={type}
      className={`${variantClasses[variant]}${className ? ` ${className}` : ''}`}
      {...props}
    />
  )
}
