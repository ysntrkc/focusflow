import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { playCompletionTone, playSoftNudgeChime, previewCompletionSound } from './sound'
import {
  DEFAULT_SOUND_SETTINGS,
  SOUND_SETTINGS_STORAGE_KEY,
  parseSoundSettings,
  readSoundSettings,
  writeSoundSettings,
} from './soundSettings'

interface FakeOscillator { type: string; frequencies: number[] }

let oscillators: FakeOscillator[]
let peaks: number[]

class FakeAudioContext {
  currentTime = 0
  destination = {}
  createOscillator() {
    const oscillator: FakeOscillator & Record<string, unknown> = {
      type: 'sine',
      frequencies: [],
      frequency: { setValueAtTime: (value: number) => { oscillator.frequencies.push(value) } },
      connect: () => undefined,
      start: () => undefined,
      stop: () => undefined,
    }
    oscillators.push(oscillator)
    return oscillator
  }
  createGain() {
    let ramp = 0
    return {
      gain: {
        setValueAtTime: () => undefined,
        exponentialRampToValueAtTime: (value: number) => {
          if (ramp++ === 0) peaks.push(value)
        },
      },
      connect: () => undefined,
    }
  }
  close() { return Promise.resolve() }
}

beforeEach(() => {
  oscillators = []
  peaks = []
  window.localStorage.clear()
  vi.stubGlobal('AudioContext', FakeAudioContext)
})

afterEach(() => {
  vi.unstubAllGlobals()
  window.localStorage.clear()
})

test('should_use_defaults_when_storage_is_empty_or_invalid', () => {
  expect(readSoundSettings()).toEqual(DEFAULT_SOUND_SETTINGS)
  expect(parseSoundSettings('not json')).toEqual(DEFAULT_SOUND_SETTINGS)
  expect(parseSoundSettings(JSON.stringify({ completionSound: 'siren', volume: 250, nudgeSound: 'yes' })))
    .toEqual({ completionSound: 'chime', volume: 100, nudgeSound: true })
})

test('should_round_trip_settings_through_storage', () => {
  writeSoundSettings({ completionSound: 'bell', volume: 35, nudgeSound: false })
  expect(window.localStorage.getItem(SOUND_SETTINGS_STORAGE_KEY)).not.toBeNull()
  expect(readSoundSettings()).toEqual({ completionSound: 'bell', volume: 35, nudgeSound: false })
})

test('should_play_the_original_chime_at_its_old_level_when_settings_are_default', () => {
  playCompletionTone()
  expect(oscillators.map((oscillator) => oscillator.frequencies[0])).toEqual([440, 659.25])
  expect(peaks[0]).toBeCloseTo(0.14)
})

test('should_play_the_chosen_sound_scaled_by_volume', () => {
  writeSoundSettings({ completionSound: 'digital', volume: 50, nudgeSound: true })
  playCompletionTone()
  expect(oscillators).toHaveLength(4)
  expect(oscillators.every((oscillator) => oscillator.type === 'square')).toBe(true)
  expect(peaks[0]).toBeCloseTo(0.035)
})

test('should_stay_silent_when_completion_sound_is_off_or_volume_is_zero', () => {
  writeSoundSettings({ completionSound: 'off', volume: 70, nudgeSound: true })
  playCompletionTone()
  writeSoundSettings({ completionSound: 'bell', volume: 0, nudgeSound: true })
  playCompletionTone()
  playSoftNudgeChime()
  expect(oscillators).toHaveLength(0)
})

test('should_skip_the_nudge_chime_when_nudge_sound_is_disabled', () => {
  writeSoundSettings({ completionSound: 'chime', volume: 70, nudgeSound: false })
  playSoftNudgeChime()
  expect(oscillators).toHaveLength(0)

  writeSoundSettings({ completionSound: 'off', volume: 70, nudgeSound: true })
  playSoftNudgeChime()
  expect(oscillators).toHaveLength(1)
  expect(peaks[0]).toBeCloseTo(0.0805)
})

test('should_preview_a_sound_without_saving_it', () => {
  previewCompletionSound('rise', 100)
  expect(oscillators.map((oscillator) => oscillator.frequencies[0])).toEqual([523.25, 659.25, 783.99])
  expect(window.localStorage.getItem(SOUND_SETTINGS_STORAGE_KEY)).toBeNull()
})
