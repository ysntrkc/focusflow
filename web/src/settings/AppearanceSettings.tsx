import { t } from '../i18n'
import { setNowPanelEverywhere, useNowPanelEverywhere } from '../shell/nowPanelPreference'
import { Card } from '../ui/Card'
import { Switch } from '../ui/Switch'
import { ThemeSection } from './ThemeSection'

/** Görünüm: theme and layout choices kept on this device. */
export function AppearanceSettings() {
  const everywhere = useNowPanelEverywhere()
  return (
    <div className="space-y-8">
      <ThemeSection />
      <Card padded className="flex items-center justify-between gap-4">
        <div className="min-w-0">
          <p id="now-panel-everywhere" className="text-[0.90625rem]">{t('now.everywhere')}</p>
          <p className="text-[0.8125rem] text-ink-soft">{t('now.everywhereHint')}</p>
        </div>
        <Switch
          aria-labelledby="now-panel-everywhere"
          checked={everywhere}
          onCheckedChange={setNowPanelEverywhere}
        />
      </Card>
    </div>
  )
}
