import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest'
import { resetNativeBridgeCache } from '../native'
import {
  THEME_STORAGE_KEY,
  applyTheme,
  initTheme,
  readThemePreference,
  resolveTheme,
  writeThemePreference,
} from './theme'

const setTheme = vi.hoisted(() => vi.fn<(theme: string | null) => Promise<void>>())

vi.mock('@tauri-apps/api/window', () => ({
  getCurrentWindow: () => ({ setTheme }),
}))

type ChangeListener = () => void

function mockSystemDark(initial: boolean) {
  const listeners = new Set<ChangeListener>()
  const media = {
    matches: initial,
    addEventListener: (_: string, listener: ChangeListener) => listeners.add(listener),
    removeEventListener: (_: string, listener: ChangeListener) => listeners.delete(listener),
  }
  vi.stubGlobal('matchMedia', vi.fn(() => media))
  return {
    set(dark: boolean) {
      media.matches = dark
      listeners.forEach((listener) => listener())
    },
  }
}

function themeColors(): string[] {
  return Array.from(document.querySelectorAll<HTMLMetaElement>('meta[name="theme-color"]')).map(
    (meta) => meta.content,
  )
}

describe('theme', () => {
  let cleanup: (() => void) | undefined

  beforeEach(() => {
    localStorage.clear()
    document.head.innerHTML =
      '<meta name="theme-color" content="#F4F5F8" media="(prefers-color-scheme: light)" />' +
      '<meta name="theme-color" content="#0F1117" media="(prefers-color-scheme: dark)" />'
    delete document.documentElement.dataset.theme
    setTheme.mockReset().mockResolvedValue(undefined)
  })

  afterEach(() => {
    cleanup?.()
    cleanup = undefined
    vi.unstubAllGlobals()
    vi.unstubAllEnvs()
    vi.useRealTimers()
    resetNativeBridgeCache()
  })

  test('should_default_to_system_when_nothing_or_garbage_is_stored', () => {
    expect(readThemePreference()).toBe('system')
    localStorage.setItem(THEME_STORAGE_KEY, 'sepia')
    expect(readThemePreference()).toBe('system')
    localStorage.setItem(THEME_STORAGE_KEY, 'dark')
    expect(readThemePreference()).toBe('dark')
  })

  test('should_follow_os_when_preference_is_system', () => {
    expect(resolveTheme('system', true)).toBe('dark')
    expect(resolveTheme('system', false)).toBe('light')
    expect(resolveTheme('light', true)).toBe('light')
    expect(resolveTheme('dark', false)).toBe('dark')
  })

  test('should_set_data_theme_and_browser_chrome_color_when_applied', () => {
    mockSystemDark(false)
    applyTheme('dark')
    expect(document.documentElement.dataset.theme).toBe('dark')
    expect(document.documentElement.style.colorScheme).toBe('dark')
    expect(themeColors()).toEqual(['#0F1117', '#0F1117'])

    applyTheme('light')
    expect(document.documentElement.dataset.theme).toBe('light')
    expect(themeColors()).toEqual(['#F4F5F8', '#F4F5F8'])
  })

  test('should_track_os_changes_only_when_preference_is_system', () => {
    const system = mockSystemDark(false)
    cleanup = initTheme()
    expect(document.documentElement.dataset.theme).toBe('light')

    system.set(true)
    expect(document.documentElement.dataset.theme).toBe('dark')

    writeThemePreference('light')
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('light')
    expect(document.documentElement.dataset.theme).toBe('light')

    system.set(true)
    expect(document.documentElement.dataset.theme).toBe('light')
  })

  test('should_apply_choice_from_another_window_when_storage_changes', () => {
    mockSystemDark(false)
    cleanup = initTheme()
    localStorage.setItem(THEME_STORAGE_KEY, 'dark')
    window.dispatchEvent(new StorageEvent('storage', { key: THEME_STORAGE_KEY }))
    expect(document.documentElement.dataset.theme).toBe('dark')
  })

  test('should_pick_up_stored_choice_when_polling', () => {
    vi.useFakeTimers()
    mockSystemDark(false)
    cleanup = initTheme({ pollMs: 2000 })
    localStorage.setItem(THEME_STORAGE_KEY, 'dark')
    vi.advanceTimersByTime(2000)
    expect(document.documentElement.dataset.theme).toBe('dark')
  })

  test('should_set_native_window_theme_when_desktop_main_window', async () => {
    vi.stubEnv('VITE_NATIVE', 'tauri')
    mockSystemDark(true)
    cleanup = initTheme({ nativeWindow: true })
    await vi.waitFor(() => expect(setTheme).toHaveBeenCalledWith(null))

    writeThemePreference('light')
    await vi.waitFor(() => expect(setTheme).toHaveBeenLastCalledWith('light'))
  })
})
