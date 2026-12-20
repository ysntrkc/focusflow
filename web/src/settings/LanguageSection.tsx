import { changeLocale } from '../i18n/changeLocale'
import { getLocale, isLocale, LOCALES, t, type Locale } from '../i18n'

// Language names stay in their own language so either can be found whatever the current one.
const LANGUAGE_NAMES: Record<Locale, string> = { tr: 'Türkçe', en: 'English' }

export function LanguageSection() {
  return (
    <section aria-labelledby="language-settings-title" className="space-y-4 border-b border-line pb-8">
      <h2 id="language-settings-title">{t('settings.language')}</h2>
      <div className="max-w-xs space-y-1.5">
        <label htmlFor="settings-language">{t('settings.language')}</label>
        <select
          id="settings-language"
          value={getLocale()}
          onChange={(event) => {
            const value = event.target.value
            if (isLocale(value)) void changeLocale(value)
          }}
        >
          {LOCALES.map((locale) => (
            <option key={locale} value={locale} lang={locale}>
              {LANGUAGE_NAMES[locale]}
            </option>
          ))}
        </select>
        <p className="muted">{t('settings.languageHint')}</p>
      </div>
    </section>
  )
}

/** Compact switch for signed-out pages: offers the other language by its own name. */
export function LanguageToggle() {
  const other: Locale = getLocale() === 'tr' ? 'en' : 'tr'
  return (
    <button
      type="button"
      lang={other}
      onClick={() => { void changeLocale(other) }}
      className="text-[0.875rem] font-semibold text-ink-soft hover:text-ink"
    >
      {LANGUAGE_NAMES[other]}
    </button>
  )
}
