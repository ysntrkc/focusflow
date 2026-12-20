import { describe, expect, test } from 'vitest'
import { parseTaskEstimateMinutes } from './estimateInput'

describe('parseTaskEstimateMinutes', () => {
  test('should_parseMinutesAndHoursFormats', () => {
    expect(parseTaskEstimateMinutes('')).toEqual({ minutes: null, error: null, usedHours: false })
    expect(parseTaskEstimateMinutes('45')).toEqual({ minutes: 45, error: null, usedHours: false })
    expect(parseTaskEstimateMinutes('90 dk')).toEqual({ minutes: 90, error: null, usedHours: false })
    expect(parseTaskEstimateMinutes('1.5 sa')).toEqual({ minutes: 90, error: null, usedHours: true })
    expect(parseTaskEstimateMinutes('1,5 saat')).toEqual({ minutes: 90, error: null, usedHours: true })
    expect(parseTaskEstimateMinutes('2h')).toEqual({ minutes: 120, error: null, usedHours: true })
    expect(parseTaskEstimateMinutes('1 sa 30 dk')).toEqual({ minutes: 90, error: null, usedHours: true })
  })

  test('should_rejectInvalidOrOutOfRangeValues', () => {
    expect(parseTaskEstimateMinutes('0').error).not.toBeNull()
    expect(parseTaskEstimateMinutes('20000').error).not.toBeNull()
    expect(parseTaskEstimateMinutes('abc').error).not.toBeNull()
    expect(parseTaskEstimateMinutes('-5').error).not.toBeNull()
  })
})
