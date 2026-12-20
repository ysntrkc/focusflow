import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, test } from 'vitest'
import { THEME_STORAGE_KEY, initTheme } from '../theme/theme'
import { ThemeSection } from './ThemeSection'

describe('ThemeSection', () => {
  let cleanup: (() => void) | undefined

  beforeEach(() => {
    localStorage.clear()
    delete document.documentElement.dataset.theme
  })

  afterEach(() => {
    cleanup?.()
  })

  test('should_check_system_when_no_choice_is_stored', () => {
    render(<ThemeSection />)
    expect(screen.getByRole('radio', { name: 'Sistem' })).toBeChecked()
  })

  test('should_store_and_apply_theme_when_user_picks_one', async () => {
    const user = userEvent.setup()
    cleanup = initTheme()
    render(<ThemeSection />)

    await user.click(screen.getByRole('radio', { name: 'Koyu' }))

    expect(screen.getByRole('radio', { name: 'Koyu' })).toBeChecked()
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('dark')
    expect(document.documentElement.dataset.theme).toBe('dark')

    await user.click(screen.getByRole('radio', { name: 'Açık' }))
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('light')
    expect(document.documentElement.dataset.theme).toBe('light')
  })

  test('should_follow_choice_from_another_tab_when_storage_changes', () => {
    render(<ThemeSection />)
    act(() => {
      localStorage.setItem(THEME_STORAGE_KEY, 'dark')
      window.dispatchEvent(new StorageEvent('storage', { key: THEME_STORAGE_KEY }))
    })
    expect(screen.getByRole('radio', { name: 'Koyu' })).toBeChecked()
  })
})
