import { formatCountdown } from '../lib/date'
import { useRemaining } from '../timer/TimerProvider'

export function FocusCountdown({
  isActive,
  isFlow,
  fallbackSeconds,
  className,
}: {
  isActive: boolean
  isFlow: boolean
  fallbackSeconds: number
  className: string
}) {
  const remainingSeconds = useRemaining()
  const displaySeconds = isActive ? remainingSeconds : fallbackSeconds
  return (
    <p aria-live="off" className={isFlow ? `${className} whitespace-nowrap` : className}>
      {isFlow && <span className="align-[0.4em] text-[0.4em]">↑ </span>}
      {formatCountdown(displaySeconds)}
    </p>
  )
}
