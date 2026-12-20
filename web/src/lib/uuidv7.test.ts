import { afterEach, expect, test, vi } from 'vitest'
import { uuidv7 } from './uuidv7'

const UUIDV7_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

afterEach(() => {
  vi.restoreAllMocks()
})

test('generates valid RFC 9562 UUIDv7 version and variant bits', () => {
  for (let i = 0; i < 50; i += 1) {
    const id = uuidv7()
    expect(id).toMatch(UUIDV7_PATTERN)

    const versionNibble = parseInt(id[14]!, 16)
    expect(versionNibble).toBe(7)

    const variantNibble = parseInt(id[19]!, 16)
    expect(variantNibble & 0b1100).toBe(0b1000)
  }
})

test('generates time-ordered ids across timestamps and within the same millisecond', () => {
  let now = 1_765_000_000_000
  vi.spyOn(Date, 'now').mockImplementation(() => now)

  const sameMs = [uuidv7(), uuidv7(), uuidv7(), uuidv7()]
  for (let i = 1; i < sameMs.length; i += 1) {
    expect(sameMs[i]! > sameMs[i - 1]!).toBe(true)
  }

  now += 50
  const later = uuidv7()
  expect(later > sameMs[sameMs.length - 1]!).toBe(true)

  now += 10_000
  const muchLater = uuidv7()
  expect(muchLater > later).toBe(true)
})
