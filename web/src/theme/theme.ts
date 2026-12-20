// Per-device appearance. Kept in localStorage like the sound settings: a laptop at night and a
// phone in daylight may want different themes, so the choice does not sync. public/theme-init.js
// applies the same key before the first paint; keep the two in step.

import { t } from '../i18n'
import { setWindowTheme } from '../native'

export const THEME_STORAGE_KEY = 'focusflow.theme'

export type ThemePreference = 'system' | 'light' | 'dark'
export type ResolvedTheme = 'light' | 'dark'

export const THEME_OPTIONS: ReadonlyArray<{ value: ThemePreference; label: string }> = [
  { value: 'system', label: t('theme.system') },
  { value: 'light', label: t('theme.light') },
  { value: 'dark', label: t('theme.dark') },
]

/** Matches --ff-ground in index.css, for the browser and OS chrome. */
const GROUND_COLORS: Record<ResolvedTheme, string> = {
  light: '#F5F6F9',
  dark: '#10121A',
}

const DARK_QUERY = '(prefers-color-scheme: dark)'

export function isThemePreference(value: unknown): value is ThemePreference {
  return value === 'system' || value === 'light' || value === 'dark'
}

export function readThemePreference(): ThemePreference {
  try {
    const stored = window.localStorage.getItem(THEME_STORAGE_KEY)
    return isThemePreference(stored) ? stored : 'system'
  } catch {
    return 'system'
  }
}

function systemPrefersDark(): boolean {
  return typeof window.matchMedia === 'function' && window.matchMedia(DARK_QUERY).matches
}

export function resolveTheme(preference: ThemePreference, prefersDark = systemPrefersDark()): ResolvedTheme {
  if (preference === 'system') return prefersDark ? 'dark' : 'light'
  return preference
}

export interface ApplyThemeOptions {
  /** Also set the native window theme (title bar). Only the main desktop window may do this. */
  nativeWindow?: boolean
}

export interface InitThemeOptions extends ApplyThemeOptions {
  /**
   * Re-read the stored choice this often. For the desktop mini timer: it is never focused and a
   * storage event from the main window's webview is not guaranteed to reach it.
   */
  pollMs?: number
}

export function applyTheme(preference: ThemePreference, options: ApplyThemeOptions = {}): ResolvedTheme {
  const resolved = resolveTheme(preference)
  const root = document.documentElement
  root.dataset.theme = resolved
  root.style.colorScheme = resolved
  document.querySelectorAll<HTMLMetaElement>('meta[name="theme-color"]').forEach((meta) => {
    meta.content = GROUND_COLORS[resolved]
  })
  if (options.nativeWindow) {
    void setWindowTheme(preference === 'system' ? null : preference).catch(() => undefined)
  }
  return resolved
}

const listeners = new Set<(preference: ThemePreference) => void>()

export function writeThemePreference(preference: ThemePreference): void {
  try {
    window.localStorage.setItem(THEME_STORAGE_KEY, preference)
  } catch {
    // Storage can be unavailable (private mode); the choice still applies until reload.
  }
  listeners.forEach((listener) => listener(preference))
}

/** Calls back when this window or another one (via storage) changes the choice. */
export function subscribeThemePreference(listener: (preference: ThemePreference) => void): () => void {
  listeners.add(listener)
  const onStorage = (event: StorageEvent) => {
    if (event.key !== null && event.key !== THEME_STORAGE_KEY) return
    listener(readThemePreference())
  }
  window.addEventListener('storage', onStorage)
  return () => {
    listeners.delete(listener)
    window.removeEventListener('storage', onStorage)
  }
}

/**
 * Applies the stored theme and keeps it current: when the OS switches (for "system"), when this
 * window changes the choice, and when another window (the mini timer, another tab) does.
 */
export function initTheme(options: InitThemeOptions = {}): () => void {
  const { pollMs, ...applyOptions } = options
  let preference = readThemePreference()
  applyTheme(preference, applyOptions)

  const update = (next: ThemePreference) => {
    if (next === preference) return
    preference = next
    applyTheme(preference, applyOptions)
  }
  const unsubscribe = subscribeThemePreference(update)
  const poll = pollMs ? window.setInterval(() => update(readThemePreference()), pollMs) : null

  const media = typeof window.matchMedia === 'function' ? window.matchMedia(DARK_QUERY) : null
  const onSystemChange = () => {
    if (preference === 'system') applyTheme(preference, { nativeWindow: false })
  }
  media?.addEventListener('change', onSystemChange)

  return () => {
    unsubscribe()
    if (poll !== null) window.clearInterval(poll)
    media?.removeEventListener('change', onSystemChange)
  }
}
