import { intlLocale, t } from '../i18n'
export const DEFAULT_TIME_ZONE = 'Europe/Istanbul'

const DAY_MS = 24 * 60 * 60 * 1000
const HOUR_MS = 60 * 60 * 1000

export function todayInTimeZone(timeZone: string = DEFAULT_TIME_ZONE, now: Date = new Date()): string {
  try {
    const parts = new Intl.DateTimeFormat('en-CA', {
      timeZone,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
    }).formatToParts(now)
    const year = parts.find((part) => part.type === 'year')?.value
    const month = parts.find((part) => part.type === 'month')?.value
    const day = parts.find((part) => part.type === 'day')?.value
    if (year && month && day) return `${year}-${month}-${day}`
  } catch {
    // Fall back to UTC date if timeZone is unsupported.
  }
  return now.toISOString().slice(0, 10)
}

export function msUntilNextMidnightInTimeZone(timeZone: string, now: Date = new Date()): number {
  const startMs = now.getTime()
  const currentDate = todayInTimeZone(timeZone, now)

  let estimateMs = startMs + DAY_MS
  try {
    const parts = new Intl.DateTimeFormat('en-GB', {
      timeZone,
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
      hourCycle: 'h23',
    }).formatToParts(now)
    const hour = Number(parts.find((part) => part.type === 'hour')?.value ?? '0') % 24
    const minute = Number(parts.find((part) => part.type === 'minute')?.value ?? '0')
    const second = Number(parts.find((part) => part.type === 'second')?.value ?? '0')
    const msIntoDay = ((hour * 60 + minute) * 60 + second) * 1000 + now.getMilliseconds()
    estimateMs = startMs + (DAY_MS - msIntoDay)
  } catch {
    // Keep the 24h fallback estimate when Intl formatting fails.
  }

  let lo = startMs
  let hi = Math.max(startMs + 1, estimateMs)

  // Handle DST fall-back days (> 24h) by stepping forward until the calendar date changes.
  for (let i = 0; i < 6 && todayInTimeZone(timeZone, new Date(hi)) === currentDate; i += 1) {
    hi += HOUR_MS
  }

  if (todayInTimeZone(timeZone, new Date(hi)) === currentDate) {
    return DAY_MS
  }

  // Binary search for the exact millisecond where the calendar date rolls over (handles DST).
  while (hi - lo > 1) {
    const mid = lo + Math.floor((hi - lo) / 2)
    if (todayInTimeZone(timeZone, new Date(mid)) === currentDate) {
      lo = mid
    } else {
      hi = mid
    }
  }

  return Math.max(50, hi - startMs + 50)
}

export function formatCalendarDateHeading(dateIso: string): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateIso)
  if (!match) return dateIso
  const year = Number(match[1])
  const month = Number(match[2])
  const day = Number(match[3])
  const anchor = new Date(Date.UTC(year, month - 1, day))
  if (
    anchor.getUTCFullYear() !== year
    || anchor.getUTCMonth() !== month - 1
    || anchor.getUTCDate() !== day
  ) {
    return dateIso
  }

  try {
    return new Intl.DateTimeFormat(intlLocale(), {
      day: 'numeric',
      month: 'long',
      weekday: 'long',
      timeZone: 'UTC',
    }).format(anchor)
  } catch {
    return dateIso
  }
}

export function formatShortCalendarDate(dateIso: string, includeYear = false): string {
  const date = new Date(`${dateIso}T00:00:00Z`)
  if (Number.isNaN(date.getTime())) return dateIso
  return new Intl.DateTimeFormat(intlLocale(), {
    day: 'numeric',
    month: 'long',
    year: includeYear ? 'numeric' : undefined,
    timeZone: 'UTC',
  }).format(date)
}

export function formatFocusedSeconds(seconds: number): string {
  const totalMinutes = Math.floor(seconds / 60)
  if (totalMinutes < 1) return ''
  const hours = Math.floor(totalMinutes / 60)
  const minutes = totalMinutes % 60
  if (hours === 0) return t('common.minutesShort', { minutes })
  if (minutes === 0) return t('common.hoursShort', { hours })
  return t('common.hoursMinutesShort', { hours, minutes })
}

export function dateKeyInTimeZone(isoInstant: string, timeZone: string = DEFAULT_TIME_ZONE): string {
  const date = new Date(isoInstant)
  if (Number.isNaN(date.getTime())) return isoInstant.slice(0, 10)
  return todayInTimeZone(timeZone, date)
}

export function shiftCalendarDate(dateIso: string, deltaDays: number): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateIso)
  if (!match) return dateIso
  const anchor = new Date(Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3]) + deltaDays))
  return anchor.toISOString().slice(0, 10)
}

export function weekStartDate(dateIso: string): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateIso)
  if (!match) return dateIso
  const anchor = new Date(Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3])))
  const daysSinceMonday = (anchor.getUTCDay() + 6) % 7
  return shiftCalendarDate(dateIso, -daysSinceMonday)
}

export function startOfDayInstantInTimeZone(dateIso: string, timeZone: string = DEFAULT_TIME_ZONE): Date {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateIso)
  if (!match) return new Date(dateIso)
  const approxMs = Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3]))
  let lo = approxMs - 18 * HOUR_MS
  let hi = approxMs + 18 * HOUR_MS

  if (todayInTimeZone(timeZone, new Date(lo)) >= dateIso || todayInTimeZone(timeZone, new Date(hi)) < dateIso) {
    return new Date(approxMs)
  }

  while (hi - lo > 1) {
    const mid = lo + Math.floor((hi - lo) / 2)
    if (todayInTimeZone(timeZone, new Date(mid)) < dateIso) {
      lo = mid
    } else {
      hi = mid
    }
  }
  return new Date(hi)
}

function wallClockAsUtcMs(instantMs: number, timeZone: string): number {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23',
  }).formatToParts(new Date(instantMs))

  const year = Number(parts.find((part) => part.type === 'year')?.value ?? '0')
  const month = Number(parts.find((part) => part.type === 'month')?.value ?? '1')
  const day = Number(parts.find((part) => part.type === 'day')?.value ?? '1')
  const hour = Number(parts.find((part) => part.type === 'hour')?.value ?? '0') % 24
  const minute = Number(parts.find((part) => part.type === 'minute')?.value ?? '0')
  const second = Number(parts.find((part) => part.type === 'second')?.value ?? '0')
  return Date.UTC(year, month - 1, day, hour, minute, second)
}

export type ZonedDateTimeResult =
  | { ok: true; instant: Date }
  | { ok: false; reason: 'invalid_input' | 'dst_transition' | 'invalid_time_zone' }

export function resolveZonedDateTime(
  dateIso: string,
  timeHm: string,
  timeZone: string = DEFAULT_TIME_ZONE,
): ZonedDateTimeResult {
  const dateMatch = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateIso)
  const timeMatch = /^(\d{2}):(\d{2})(?::(\d{2}))?$/.exec(timeHm)
  if (!dateMatch || !timeMatch) {
    return { ok: false, reason: 'invalid_input' }
  }

  const year = Number(dateMatch[1])
  const month = Number(dateMatch[2])
  const day = Number(dateMatch[3])
  const hour = Number(timeMatch[1])
  const minute = Number(timeMatch[2])
  const second = timeMatch[3] ? Number(timeMatch[3]) : 0

  if (month < 1 || month > 12 || day < 1 || day > 31 || hour > 23 || minute > 59 || second > 59) {
    return { ok: false, reason: 'invalid_input' }
  }
  const calendarCheck = new Date(Date.UTC(year, month - 1, day))
  if (
    calendarCheck.getUTCFullYear() !== year
    || calendarCheck.getUTCMonth() !== month - 1
    || calendarCheck.getUTCDate() !== day
  ) {
    return { ok: false, reason: 'invalid_input' }
  }

  const targetUtcMs = Date.UTC(year, month - 1, day, hour, minute, second)
  try {
    let guess = targetUtcMs
    for (let i = 0; i < 4; i += 1) {
      const observed = wallClockAsUtcMs(guess, timeZone)
      const diff = targetUtcMs - observed
      if (diff === 0) break
      guess += diff
    }

    const candidates = new Set<number>([guess])
    for (const deltaHours of [-12, 12]) {
      const probe = guess + deltaHours * HOUR_MS
      const probeOffset = wallClockAsUtcMs(probe, timeZone) - probe
      candidates.add(targetUtcMs - probeOffset)
    }

    const matches: number[] = []
    for (const candidate of candidates) {
      if (wallClockAsUtcMs(candidate, timeZone) === targetUtcMs) {
        matches.push(candidate)
      }
    }

    if (matches.length !== 1) {
      return { ok: false, reason: 'dst_transition' }
    }

    return { ok: true, instant: new Date(matches[0]!) }
  } catch {
    return { ok: false, reason: 'invalid_time_zone' }
  }
}

export function zonedDateTimeToInstant(
  dateIso: string,
  timeHm: string,
  timeZone: string = DEFAULT_TIME_ZONE,
): Date | null {
  const result = resolveZonedDateTime(dateIso, timeHm, timeZone)
  return result.ok ? result.instant : null
}

export function formatTimeInTimeZone(isoInstant: string, timeZone: string = DEFAULT_TIME_ZONE): string {
  const date = new Date(isoInstant)
  if (Number.isNaN(date.getTime())) return ''
  try {
    return new Intl.DateTimeFormat(intlLocale(), {
      timeZone,
      hour: '2-digit',
      minute: '2-digit',
      hourCycle: 'h23',
    }).format(date)
  } catch {
    return date.toISOString().slice(11, 16)
  }
}

export function formatCountdown(totalSeconds: number): string {
  const clamped = Math.max(0, Math.floor(totalSeconds))
  const minutes = Math.floor(clamped / 60)
  const seconds = clamped % 60
  return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`
}

export function formatWeeklyHoursNumber(focusedSeconds: number): string {
  const hours = Math.max(0, focusedSeconds) / 3600
  const rounded = Math.round(hours * 10) / 10
  try {
    return new Intl.NumberFormat(intlLocale(), { maximumFractionDigits: 1 }).format(rounded)
  } catch {
    return String(rounded)
  }
}

export function safeExternalHref(raw: string | null | undefined): string | null {
  if (!raw) return null
  const trimmed = raw.trim()
  if (!trimmed) return null
  try {
    const url = new URL(trimmed)
    if (url.protocol === 'http:' || url.protocol === 'https:') return url.href
  } catch {
    return null
  }
  return null
}
