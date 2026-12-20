import { useMemo } from 'react'
import { getErrorMessage } from '../api/client'
import { defaultUserSettings } from '../api/phase1'
import { useSettingsQuery } from '../api/queries'
import { t } from '../i18n'
import { DEFAULT_TIME_ZONE } from '../lib/date'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'
import { LanguageSection } from './LanguageSection'
import { SaveStatus } from './SaveStatus'
import { useAutoSaveSettings } from './useAutoSaveSettings'

function timeZoneOptions(current: string): string[] {
  const zones = typeof Intl.supportedValuesOf === 'function'
    ? Intl.supportedValuesOf('timeZone')
    : [DEFAULT_TIME_ZONE, 'UTC']
  const set = new Set(zones)
  set.add(DEFAULT_TIME_ZONE)
  if (current) set.add(current)
  return Array.from(set)
}

export function RegionSettings() {
  const settings = useSettingsQuery()
  const { save, status, error } = useAutoSaveSettings()
  const timeZone = settings.data?.timeZone || defaultUserSettings.timeZone || DEFAULT_TIME_ZONE
  const zones = useMemo(() => timeZoneOptions(timeZone), [timeZone])

  return (
    <div className="space-y-5">
      <header className="flex items-start justify-between gap-3">
        <h2>{t('settings.cat.language')}</h2>
        <SaveStatus status={status} />
      </header>
      {settings.isError && (
        <div role="alert" className="space-y-2">
          <p className="error">{getErrorMessage(settings.error, t('settings.loadFailed'))}</p>
          <Button onClick={() => { void settings.refetch() }}>{t('common.retry')}</Button>
        </div>
      )}
      <Card padded className="space-y-6">
        <LanguageSection />
        <div className="max-w-xs space-y-1.5 border-t border-line pt-5">
          <label htmlFor="settings-time-zone">{t('settings.timeZone')}</label>
          <select
            id="settings-time-zone"
            value={timeZone}
            disabled={!settings.isSuccess}
            onChange={(event) => save({ timeZone: event.target.value })}
          >
            {zones.map((zone) => (
              <option key={zone} value={zone}>
                {zone}
              </option>
            ))}
          </select>
          <p className="muted">{t('settings.timeZoneHint')}</p>
          {status === 'error' && (
            <p role="alert" className="error">{getErrorMessage(error, t('settings.saveFailed'))}</p>
          )}
        </div>
      </Card>
    </div>
  )
}
