import { Monitor, Moon, Sun, type LucideIcon } from 'lucide-react'
import { useEffect, useState } from 'react'
import {
  THEME_OPTIONS,
  readThemePreference,
  subscribeThemePreference,
  writeThemePreference,
  type ThemePreference,
} from '../theme/theme'

const THEME_ICONS: Record<ThemePreference, LucideIcon> = {
  system: Monitor,
  light: Sun,
  dark: Moon,
}

export function ThemeSection() {
  const [preference, setPreference] = useState<ThemePreference>(readThemePreference)

  // Another tab or window may change the choice; keep the checked option in step with it.
  useEffect(() => subscribeThemePreference(setPreference), [])

  function choose(next: ThemePreference) {
    writeThemePreference(next)
  }

  return (
    <section aria-labelledby="theme-settings-title" className="space-y-4 border-b border-line pb-8">
      <h2 id="theme-settings-title">Görünüm</h2>

      <fieldset className="space-y-1.5">
        <legend className="text-sm font-semibold">Tema</legend>
        <div className="inline-flex rounded-control border border-line bg-surface p-1">
          {THEME_OPTIONS.map((option) => {
            const Icon = THEME_ICONS[option.value]
            const checked = preference === option.value
            return (
              <label
                key={option.value}
                className={`flex min-h-9 cursor-pointer items-center gap-2 rounded-md px-3 text-sm font-semibold has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-offset-2 has-[:focus-visible]:outline-hema ${
                  checked ? 'bg-hema text-hema-ink' : 'text-ink-soft hover:text-ink'
                }`}
              >
                <input
                  type="radio"
                  name="theme"
                  value={option.value}
                  checked={checked}
                  onChange={() => choose(option.value)}
                  className="sr-only"
                />
                <Icon className="h-4 w-4" aria-hidden="true" />
                {option.label}
              </label>
            )
          })}
        </div>
      </fieldset>

      <p className="muted">
        Sistem, cihazın açık/koyu ayarını izler. Bu ayar yalnızca bu cihazda saklanır.
      </p>
    </section>
  )
}
