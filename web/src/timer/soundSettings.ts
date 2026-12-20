import { t } from '../i18n'
// Per-device sound preferences. Kept in localStorage like the desktop idle threshold: speakers,
// volume and surroundings differ between a laptop and a phone, so these do not sync.

export const SOUND_SETTINGS_STORAGE_KEY = 'focusflow.sound'

export type CompletionSound = 'chime' | 'bell' | 'rise' | 'digital' | 'wood' | 'off'

export const COMPLETION_SOUND_OPTIONS: ReadonlyArray<{ value: CompletionSound; label: string }> = [
  { value: 'chime', label: t('sound.option.chime') },
  { value: 'bell', label: t('sound.option.bell') },
  { value: 'rise', label: t('sound.option.rise') },
  { value: 'digital', label: t('sound.option.digital') },
  { value: 'wood', label: t('sound.option.wood') },
  { value: 'off', label: t('sound.option.off') },
]

export interface SoundSettings {
  completionSound: CompletionSound
  /** 0–100. */
  volume: number
  nudgeSound: boolean
}

export const DEFAULT_SOUND_SETTINGS: SoundSettings = {
  completionSound: 'chime',
  volume: 70,
  nudgeSound: true,
}

const COMPLETION_SOUNDS = new Set<string>(COMPLETION_SOUND_OPTIONS.map((option) => option.value))

export function isCompletionSound(value: unknown): value is CompletionSound {
  return typeof value === 'string' && COMPLETION_SOUNDS.has(value)
}

export function clampVolume(value: unknown): number {
  const number = typeof value === 'number' ? value : Number(value)
  if (!Number.isFinite(number)) return DEFAULT_SOUND_SETTINGS.volume
  return Math.min(100, Math.max(0, Math.round(number)))
}

export function parseSoundSettings(raw: string | null | undefined): SoundSettings {
  if (!raw) return DEFAULT_SOUND_SETTINGS
  let record: unknown
  try {
    record = JSON.parse(raw)
  } catch {
    return DEFAULT_SOUND_SETTINGS
  }
  if (typeof record !== 'object' || record === null) return DEFAULT_SOUND_SETTINGS
  const value = record as Record<string, unknown>
  return {
    completionSound: isCompletionSound(value.completionSound)
      ? value.completionSound
      : DEFAULT_SOUND_SETTINGS.completionSound,
    volume: 'volume' in value ? clampVolume(value.volume) : DEFAULT_SOUND_SETTINGS.volume,
    nudgeSound: typeof value.nudgeSound === 'boolean'
      ? value.nudgeSound
      : DEFAULT_SOUND_SETTINGS.nudgeSound,
  }
}

export function readSoundSettings(): SoundSettings {
  try {
    return parseSoundSettings(window.localStorage.getItem(SOUND_SETTINGS_STORAGE_KEY))
  } catch {
    return DEFAULT_SOUND_SETTINGS
  }
}

export function writeSoundSettings(settings: SoundSettings): void {
  try {
    window.localStorage.setItem(SOUND_SETTINGS_STORAGE_KEY, JSON.stringify({
      completionSound: settings.completionSound,
      volume: clampVolume(settings.volume),
      nudgeSound: settings.nudgeSound,
    }))
  } catch {
    // Ignore storage quota errors.
  }
}
