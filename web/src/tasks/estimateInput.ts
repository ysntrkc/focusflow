import { t } from '../i18n'
export const MAX_TASK_ESTIMATE_MINUTES = 10_000

export interface ParsedEstimate {
  minutes: number | null
  error: string | null
  usedHours: boolean
}

const INVALID_MESSAGE = t('task.estimateInvalid')
const RANGE_MESSAGE = t('task.estimateRange')

function parseNumberToken(token: string): number {
  return Number(token.replace(',', '.'))
}

/**
 * Parses a task estimate in minutes or hours.
 * Examples: "45", "45 dk", "1.5 sa", "1,5 saat", "2h", "1 sa 30 dk".
 */
export function parseTaskEstimateMinutes(raw: string): ParsedEstimate {
  const trimmed = raw.trim().toLowerCase()
  if (!trimmed) {
    return { minutes: null, error: null, usedHours: false }
  }

  // Combined hours + minutes, e.g. "1 sa 30 dk", "2s 15dk", "1h 30m"
  const combined = /^(\d+(?:[.,]\d+)?)\s*(?:saat|sa|hours?|hrs?|s|h)\s+(\d+)\s*(?:dakika|dk|minutes?|mins?|m)?$/.exec(trimmed)
  if (combined) {
    const hours = parseNumberToken(combined[1]!)
    const mins = Number(combined[2]!)
    if (!Number.isFinite(hours) || !Number.isFinite(mins)) {
      return { minutes: null, error: INVALID_MESSAGE, usedHours: true }
    }
    const total = Math.round(hours * 60 + mins)
    if (total < 1 || total > MAX_TASK_ESTIMATE_MINUTES) {
      return { minutes: null, error: RANGE_MESSAGE, usedHours: true }
    }
    return { minutes: total, error: null, usedHours: true }
  }

  // Hours only, e.g. "1.5 sa", "1,5 saat", "2h"
  const hoursOnly = /^(\d+(?:[.,]\d+)?)\s*(?:saat|sa|hours?|hrs?|s|h)$/.exec(trimmed)
  if (hoursOnly) {
    const hours = parseNumberToken(hoursOnly[1]!)
    if (!Number.isFinite(hours) || hours <= 0) {
      return { minutes: null, error: INVALID_MESSAGE, usedHours: true }
    }
    const total = Math.round(hours * 60)
    if (total < 1 || total > MAX_TASK_ESTIMATE_MINUTES) {
      return { minutes: null, error: RANGE_MESSAGE, usedHours: true }
    }
    return { minutes: total, error: null, usedHours: true }
  }

  // Plain minutes or explicit minutes unit, e.g. "45", "90 dk"
  const minutesOnly = /^(\d+)\s*(?:dakika|dk|minutes?|mins?|m)?$/.exec(trimmed)
  if (minutesOnly) {
    const total = Number(minutesOnly[1]!)
    if (!Number.isInteger(total) || total < 1 || total > MAX_TASK_ESTIMATE_MINUTES) {
      return { minutes: null, error: RANGE_MESSAGE, usedHours: false }
    }
    return { minutes: total, error: null, usedHours: false }
  }

  return { minutes: null, error: INVALID_MESSAGE, usedHours: false }
}
