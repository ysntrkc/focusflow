import {
  isNativeApp,
  requestNativeNotificationPermission,
  sendNativeNotification,
} from '../native'
import { clampVolume, readSoundSettings, type CompletionSound } from './soundSettings'
import { t } from '../i18n'

let notificationPermissionAsked = false

export function resetNotificationPermissionPrompt(): void {
  notificationPermissionAsked = false
}

export function requestNotificationPermissionOnFocusStart(): void {
  if (notificationPermissionAsked) return
  if (isNativeApp()) {
    notificationPermissionAsked = true
    void requestNativeNotificationPermission().catch(() => undefined)
    return
  }
  if (typeof window === 'undefined' || typeof Notification === 'undefined') return
  if (Notification.permission !== 'default') {
    notificationPermissionAsked = true
    return
  }

  notificationPermissionAsked = true
  try {
    void Promise.resolve(Notification.requestPermission()).catch(() => undefined)
  } catch {
    // Ignore environments where Notification.requestPermission throws.
  }
}

export function showFocusCompleteNotification(taskTitle?: string | null): void {
  const title = t('timer.completeTitle')
  const body = taskTitle
    ? t('timer.completeBodyTask', { title: taskTitle })
    : t('timer.completeBody')

  if (isNativeApp()) {
    void sendNativeNotification(title, body).catch(() => undefined)
    return
  }
  if (typeof window === 'undefined' || typeof Notification === 'undefined') return
  if (Notification.permission !== 'granted') return

  try {
    new Notification(title, { body })
  } catch {
    // Ignore environments where Notification constructor is unsupported.
  }
}

export function showFlowNudgeNotification(thresholdMinutes: number): void {
  const title = t('timer.nudgeTitle')
  const body = t('timer.nudge', { minutes: thresholdMinutes })

  if (isNativeApp()) {
    void sendNativeNotification(title, body).catch(() => undefined)
    return
  }
  if (typeof window === 'undefined' || typeof Notification === 'undefined') return
  if (Notification.permission !== 'granted') return

  try {
    new Notification(title, { body })
  } catch {
    // Ignore environments where Notification constructor is unsupported.
  }
}

type Waveform = 'sine' | 'triangle' | 'square'

interface Note {
  frequency: number
  /** Seconds from the start of the sound. */
  start: number
  /** Seconds until the note has faded out. */
  duration: number
  /** Peak gain at full volume (100). */
  peak: number
  type?: Waveform
}

// Peaks are for volume 100; the default volume (70) keeps the original chime at its old level.
const COMPLETION_SOUNDS: Record<Exclude<CompletionSound, 'off'>, Note[]> = {
  // Calm two-note fifth (A4 -> E5).
  chime: [
    { frequency: 440, start: 0, duration: 0.28, peak: 0.2 },
    { frequency: 659.25, start: 0.2, duration: 0.42, peak: 0.2 },
  ],
  // A struck bell: G5 with two inharmonic partials and a long tail.
  bell: [
    { frequency: 783.99, start: 0, duration: 1.6, peak: 0.18 },
    { frequency: 783.99 * 2.76, start: 0, duration: 0.9, peak: 0.05 },
    { frequency: 783.99 * 5.4, start: 0, duration: 0.4, peak: 0.02 },
  ],
  // Rising major triad (C5 -> E5 -> G5).
  rise: [
    { frequency: 523.25, start: 0, duration: 0.3, peak: 0.18 },
    { frequency: 659.25, start: 0.15, duration: 0.3, peak: 0.18 },
    { frequency: 783.99, start: 0.3, duration: 0.55, peak: 0.18 },
  ],
  // Two pairs of short square beeps, like a kitchen timer.
  digital: [
    { frequency: 1046.5, start: 0, duration: 0.09, peak: 0.07, type: 'square' },
    { frequency: 1046.5, start: 0.14, duration: 0.09, peak: 0.07, type: 'square' },
    { frequency: 1046.5, start: 0.45, duration: 0.09, peak: 0.07, type: 'square' },
    { frequency: 1046.5, start: 0.59, duration: 0.09, peak: 0.07, type: 'square' },
  ],
  // Two short, dull knocks.
  wood: [
    { frequency: 392, start: 0, duration: 0.12, peak: 0.25, type: 'triangle' },
    { frequency: 523.25, start: 0.16, duration: 0.14, peak: 0.25, type: 'triangle' },
  ],
}

const NUDGE_CHIME: Note[] = [{ frequency: 523.25, start: 0, duration: 0.35, peak: 0.115 }]

function playNotes(notes: Note[], volume: number): void {
  const scale = clampVolume(volume) / 100
  if (scale <= 0 || notes.length === 0) return
  if (typeof window === 'undefined') return
  const AudioCtx = window.AudioContext
    ?? (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext
  if (typeof AudioCtx !== 'function') return

  try {
    const context = new AudioCtx()
    const now = context.currentTime
    let end = 0

    for (const note of notes) {
      const startAt = now + note.start
      const oscillator = context.createOscillator()
      const gain = context.createGain()
      oscillator.type = note.type ?? 'sine'
      oscillator.frequency.setValueAtTime(note.frequency, startAt)
      gain.gain.setValueAtTime(0.0001, startAt)
      gain.gain.exponentialRampToValueAtTime(Math.max(0.0002, note.peak * scale), startAt + 0.02)
      gain.gain.exponentialRampToValueAtTime(0.0001, startAt + note.duration)
      oscillator.connect(gain)
      gain.connect(context.destination)
      oscillator.start(startAt)
      oscillator.stop(startAt + note.duration + 0.02)
      end = Math.max(end, note.start + note.duration)
    }

    window.setTimeout(() => {
      void context.close().catch(() => undefined)
    }, Math.ceil((end + 0.3) * 1000))
  } catch {
    // Ignore audio context errors (e.g., autoplay policy or headless browser).
  }
}

/** Plays a completion sound regardless of the saved choice; used by the settings preview. */
export function previewCompletionSound(sound: CompletionSound, volume: number): void {
  if (sound === 'off') return
  playNotes(COMPLETION_SOUNDS[sound], volume)
}

export function playSoftNudgeChime(): void {
  const settings = readSoundSettings()
  if (!settings.nudgeSound) return
  playNotes(NUDGE_CHIME, settings.volume)
}

export function playCompletionTone(): void {
  const settings = readSoundSettings()
  previewCompletionSound(settings.completionSound, settings.volume)
}
