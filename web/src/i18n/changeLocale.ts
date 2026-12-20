import { setNativeLocale } from '../native'
import { getLocale, setLocale, type Locale } from './index'

/**
 * Saves the language, tells the desktop shell (tray menu, notifications) and reloads, so every
 * string, including the module-level ones, is resolved again. Other windows of the app, such as
 * the mini timer, follow through the storage event (see reloadOnLocaleChange).
 */
export async function changeLocale(locale: Locale, reload: () => void = () => window.location.reload()): Promise<void> {
  if (locale === getLocale()) return
  setLocale(locale)
  try {
    await setNativeLocale(locale)
  } catch {
    // The desktop shell picks the language up again on the next start.
  }
  reload()
}
