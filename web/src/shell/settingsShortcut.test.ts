import { expect, test } from 'vitest'
import { isSettingsShortcut } from './settingsShortcut'

const base = { key: ',', metaKey: false, ctrlKey: false, altKey: false, shiftKey: false }

test('should_match_cmd_comma_when_on_mac', () => {
  expect(isSettingsShortcut({ ...base, metaKey: true }, true)).toBe(true)
  expect(isSettingsShortcut({ ...base, ctrlKey: true }, true)).toBe(false)
})

test('should_match_ctrl_comma_when_not_on_mac', () => {
  expect(isSettingsShortcut({ ...base, ctrlKey: true }, false)).toBe(true)
  expect(isSettingsShortcut({ ...base, metaKey: true }, false)).toBe(false)
})

test('should_not_match_when_extra_modifier_or_other_key', () => {
  expect(isSettingsShortcut({ ...base, metaKey: true, shiftKey: true }, true)).toBe(false)
  expect(isSettingsShortcut({ ...base, ctrlKey: true, altKey: true }, false)).toBe(false)
  expect(isSettingsShortcut({ ...base, key: '.', ctrlKey: true }, false)).toBe(false)
  expect(isSettingsShortcut(base, false)).toBe(false)
})
