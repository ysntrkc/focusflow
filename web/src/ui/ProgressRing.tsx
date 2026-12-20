import type { ReactNode } from 'react'

export type RingTone = 'hema' | 'eosin' | 'sage'

export interface ProgressRingProps {
  /** Share of the ring that is filled, from 0 to 1. */
  value: number
  size: number
  stroke?: number
  tone?: RingTone
  /** Accessible name; without it the ring is decorative. */
  label?: string
  children?: ReactNode
}

const toneVar: Record<RingTone, string> = {
  hema: 'var(--ff-hema)',
  eosin: 'var(--ff-eosin)',
  sage: 'var(--ff-sage)',
}

export function ProgressRing({ value, size, stroke = 8, tone = 'hema', label, children }: ProgressRingProps) {
  const clamped = Number.isFinite(value) ? Math.min(1, Math.max(0, value)) : 0
  const radius = (size - stroke) / 2
  const circumference = 2 * Math.PI * radius
  const a11y = label
    ? {
        role: 'progressbar',
        'aria-label': label,
        'aria-valuemin': 0,
        'aria-valuemax': 100,
        'aria-valuenow': Math.round(clamped * 100),
      }
    : {}
  return (
    <div className="relative shrink-0" style={{ width: size, height: size }} {...a11y}>
      <svg aria-hidden="true" width={size} height={size} viewBox={`0 0 ${size} ${size}`} className="-rotate-90">
        <circle cx={size / 2} cy={size / 2} r={radius} fill="none" stroke="var(--ff-line)" strokeWidth={stroke} />
        <circle
          data-testid="progress-ring-value"
          cx={size / 2}
          cy={size / 2}
          r={radius}
          fill="none"
          stroke={toneVar[tone]}
          strokeWidth={stroke}
          strokeLinecap="round"
          strokeDasharray={`${(circumference * clamped).toFixed(2)} ${circumference.toFixed(2)}`}
          className="transition-[stroke-dasharray] duration-1000 ease-linear"
        />
      </svg>
      {children ? <div className="absolute inset-0 flex flex-col items-center justify-center">{children}</div> : null}
    </div>
  )
}
