// Interface language. Per device (like sound and idle settings), stored in localStorage and read
// once at startup: every string is resolved through t() at render or module-load time, so a
// language change saves the choice and reloads the window (see changeLocale).

import { catalog, type MessageKey } from './catalog'
import type { Message } from './define'

export type Locale = 'tr' | 'en'
export type { MessageKey }

export const LOCALE_STORAGE_KEY = 'focusflow.locale'
export const DEFAULT_LOCALE: Locale = 'tr'
export const LOCALES: readonly Locale[] = ['tr', 'en']

const dictionaries: Record<Locale, Record<MessageKey, Message>> = catalog
const intlLocales: Record<Locale, string> = { tr: 'tr-TR', en: 'en-GB' }

export function isLocale(value: unknown): value is Locale {
  return value === 'tr' || value === 'en'
}

function readStoredLocale(): Locale {
  try {
    const stored = globalThis.localStorage?.getItem(LOCALE_STORAGE_KEY)
    return isLocale(stored) ? stored : DEFAULT_LOCALE
  } catch {
    return DEFAULT_LOCALE
  }
}

let current: Locale = readStoredLocale()

export function getLocale(): Locale {
  return current
}

/** BCP 47 tag for Intl formatters in the current language. */
export function intlLocale(): string {
  return intlLocales[current]
}

/** Switches the in-memory language and remembers it. Does not re-render: see changeLocale. */
export function setLocale(locale: Locale): void {
  current = locale
  try {
    globalThis.localStorage?.setItem(LOCALE_STORAGE_KEY, locale)
  } catch {
    // Private mode or quota: the choice lasts for this page only.
  }
  if (typeof document !== 'undefined') document.documentElement.lang = locale
}

export type MessageParams = Record<string, string | number>

const pluralRules = new Map<Locale, Intl.PluralRules>()

function pluralCategory(count: number): Intl.LDMLPluralRule {
  let rules = pluralRules.get(current)
  if (!rules) {
    rules = new Intl.PluralRules(intlLocales[current])
    pluralRules.set(current, rules)
  }
  return rules.select(count)
}

/**
 * Resolves a message in the current language. `{name}` placeholders take values from params;
 * a plural message picks `one` or `other` by params.count.
 */
export function t(key: MessageKey, params?: MessageParams): string {
  const message = dictionaries[current][key] ?? dictionaries.tr[key]
  let text: string
  if (typeof message === 'string') {
    text = message
  } else {
    const count = Number(params?.count ?? 0)
    text = pluralCategory(count) === 'one' ? message.one : message.other
  }
  if (!params) return text
  return text.replace(/\{(\w+)\}/g, (match, name: string) =>
    name in params ? String(params[name]) : match,
  )
}

if (typeof document !== 'undefined') document.documentElement.lang = current

/** Reloads this window when another window of the app changes the language. */
export function reloadOnLocaleChange(reload: () => void = () => window.location.reload()): () => void {
  function handleStorage(event: StorageEvent) {
    if (event.key !== LOCALE_STORAGE_KEY || !isLocale(event.newValue) || event.newValue === current) return
    current = event.newValue
    reload()
  }
  window.addEventListener('storage', handleStorage)
  return () => window.removeEventListener('storage', handleStorage)
}
