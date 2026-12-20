import type { TimerSnapshot } from '../api/timer'
import { computeFlowElapsedSeconds, isFlowFocus } from './clock'

/**
 * Share of the running phase that has passed, for progress rings. A timed phase is measured
 * against its real length (time already run plus what is left), so task durations, presets,
 * pauses and +5 min all count. Flow counts up, so its ring fills once per `lapSeconds`.
 */
export function phaseProgress(snapshot: TimerSnapshot, remainingSeconds: number, lapSeconds: number): {
  value: number
  totalSeconds: number
} {
  if (isFlowFocus(snapshot)) {
    const lap = Math.max(1, lapSeconds)
    return { value: (remainingSeconds % lap) / lap, totalSeconds: lap }
  }
  const elapsed = computeFlowElapsedSeconds(snapshot)
  const total = Math.max(1, elapsed + Math.max(0, remainingSeconds))
  return { value: elapsed / total, totalSeconds: total }
}
