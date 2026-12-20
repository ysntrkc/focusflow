import { describe, expect, test } from 'vitest'
import { resolveZonedDateTime, zonedDateTimeToInstant } from './date'

describe('zonedDateTimeToInstant DST and zone validation (#10)', () => {
  test('rejects nonexistent spring-forward wall-clock times', () => {
    // 2026-03-08 02:00 -> 03:00 in America/New_York; 02:30 never exists.
    expect(zonedDateTimeToInstant('2026-03-08', '02:30', 'America/New_York')).toBeNull()
    expect(resolveZonedDateTime('2026-03-08', '02:30', 'America/New_York')).toEqual({
      ok: false,
      reason: 'dst_transition',
    })
  })

  test('rejects ambiguous fall-back wall-clock times', () => {
    // 2026-11-01 01:00..01:59 occurs twice in America/New_York (EDT and EST).
    expect(zonedDateTimeToInstant('2026-11-01', '01:30', 'America/New_York')).toBeNull()
    expect(resolveZonedDateTime('2026-11-01', '01:30', 'America/New_York')).toEqual({
      ok: false,
      reason: 'dst_transition',
    })
  })

  test('rejects invalid time zones', () => {
    expect(zonedDateTimeToInstant('2026-12-15', '09:00', 'Invalid/Zone')).toBeNull()
    expect(resolveZonedDateTime('2026-12-15', '09:00', 'Invalid/Zone')).toEqual({
      ok: false,
      reason: 'invalid_time_zone',
    })
  })

  test('converts unambiguous times around DST boundaries accurately', () => {
    expect(
      zonedDateTimeToInstant('2026-03-08', '01:30', 'America/New_York')?.toISOString(),
    ).toBe('2026-03-08T06:30:00.000Z')
    expect(
      zonedDateTimeToInstant('2026-03-08', '03:30', 'America/New_York')?.toISOString(),
    ).toBe('2026-03-08T07:30:00.000Z')
    expect(
      zonedDateTimeToInstant('2026-11-01', '00:30', 'America/New_York')?.toISOString(),
    ).toBe('2026-11-01T04:30:00.000Z')
    expect(
      zonedDateTimeToInstant('2026-11-01', '02:30', 'America/New_York')?.toISOString(),
    ).toBe('2026-11-01T07:30:00.000Z')
  })
})
