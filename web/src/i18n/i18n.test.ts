import { afterEach, expect, test, vi } from 'vitest'
import { areas, catalog } from './catalog'
import { changeLocale } from './changeLocale'
import { getLocale, intlLocale, LOCALE_STORAGE_KEY, reloadOnLocaleChange, setLocale, t } from './index'

afterEach(() => {
  setLocale('tr')
  localStorage.clear()
})

function placeholders(message: string | { one: string; other: string }): string[] {
  const text = typeof message === 'string' ? message : `${message.one} ${message.other}`
  return [...new Set(text.match(/\{\w+\}/g) ?? [])].sort()
}

test('should_defaultToTurkish_when_noLanguageIsStored', () => {
  expect(getLocale()).toBe('tr')
  expect(t('nav.settings')).toBe('Ayarlar')
  expect(intlLocale()).toBe('tr-TR')
})

test('should_translateAndRemember_when_localeIsSetToEnglish', () => {
  setLocale('en')
  expect(t('nav.settings')).toBe('Settings')
  expect(intlLocale()).toBe('en-GB')
  expect(localStorage.getItem(LOCALE_STORAGE_KEY)).toBe('en')
  expect(document.documentElement.lang).toBe('en')
})

test('should_fillPlaceholdersAndPickPluralForm_when_paramsAreGiven', () => {
  setLocale('en')
  expect(t('timer.nudge', { minutes: 50 })).toBe("It's been 50 min — want a break?")
  expect(t('history.distractions', { count: 1 })).toBe('1 distraction')
  expect(t('history.distractions', { count: 3 })).toBe('3 distractions')
  setLocale('tr')
  expect(t('history.distractions', { count: 3 })).toBe('3 dağılma')
})

test('should_haveEveryKeyInBothLanguagesWithSamePlaceholders_when_catalogIsBuilt', () => {
  const trKeys = Object.keys(catalog.tr).sort()
  expect(Object.keys(catalog.en).sort()).toEqual(trKeys)
  for (const key of trKeys as (keyof typeof catalog.tr)[]) {
    expect(catalog.en[key], key).toBeTruthy()
    expect(placeholders(catalog.en[key]), key).toEqual(placeholders(catalog.tr[key]))
  }
})

test('should_notRedefineAKey_when_twoAreasAreMerged', () => {
  const total = areas.reduce((sum, area) => sum + Object.keys(area.tr).length, 0)
  expect(Object.keys(catalog.tr)).toHaveLength(total)
})

test('should_saveAndReload_when_languageChanges', async () => {
  const reload = vi.fn()
  await changeLocale('en', reload)
  expect(getLocale()).toBe('en')
  expect(localStorage.getItem(LOCALE_STORAGE_KEY)).toBe('en')
  expect(reload).toHaveBeenCalledOnce()

  reload.mockClear()
  await changeLocale('en', reload)
  expect(reload).not.toHaveBeenCalled()
})

test('should_reloadOtherWindow_when_anotherWindowChangesLanguage', () => {
  const reload = vi.fn()
  const stop = reloadOnLocaleChange(reload)
  window.dispatchEvent(new StorageEvent('storage', { key: LOCALE_STORAGE_KEY, newValue: 'en' }))
  expect(reload).toHaveBeenCalledOnce()
  expect(getLocale()).toBe('en')
  window.dispatchEvent(new StorageEvent('storage', { key: 'focusflow.sound', newValue: 'x' }))
  expect(reload).toHaveBeenCalledOnce()
  stop()
})
