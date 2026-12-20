import type { ComponentPropsWithRef } from 'react'

export interface SwitchProps extends Omit<ComponentPropsWithRef<'button'>, 'onChange' | 'role' | 'type'> {
  checked: boolean
  onCheckedChange: (checked: boolean) => void
}

/** An on/off control that saves on change. Name it with aria-label or aria-labelledby. */
export function Switch({ checked, onCheckedChange, className = '', disabled, ...props }: SwitchProps) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      disabled={disabled}
      onClick={() => onCheckedChange(!checked)}
      className={`inline-flex h-[26px] w-11 shrink-0 cursor-pointer items-center rounded-full p-[3px] transition-colors disabled:cursor-not-allowed disabled:opacity-55 ${
        checked ? 'justify-end bg-hema' : 'justify-start bg-line'
      }${className ? ` ${className}` : ''}`}
      {...props}
    >
      <span aria-hidden="true" className="size-5 rounded-full bg-white shadow-[0_1px_2px_rgb(0_0_0/0.25)]" />
    </button>
  )
}
