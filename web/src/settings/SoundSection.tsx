import { Volume2 } from 'lucide-react'
import { useState } from 'react'
import { previewCompletionSound } from '../timer/sound'
import {
  COMPLETION_SOUND_OPTIONS,
  clampVolume,
  isCompletionSound,
  readSoundSettings,
  writeSoundSettings,
  type SoundSettings,
} from '../timer/soundSettings'
import { Button } from '../ui/Button'
import { t } from '../i18n'

export function SoundSection() {
  const [settings, setSettings] = useState<SoundSettings>(readSoundSettings)

  function update(patch: Partial<SoundSettings>) {
    const next = { ...settings, ...patch }
    setSettings(next)
    writeSoundSettings(next)
  }

  const soundOff = settings.completionSound === 'off'

  return (
    <section aria-labelledby="sound-settings-title" className="space-y-4 border-b border-line pb-8">
      <h2 id="sound-settings-title">{t('sound.title')}</h2>

      <div className="max-w-xs space-y-1.5">
        <label htmlFor="sound-completion">{t('sound.completion')}</label>
        <div className="flex items-end gap-2">
          <select
            id="sound-completion"
            value={settings.completionSound}
            onChange={(event) => {
              const value = event.target.value
              if (!isCompletionSound(value)) return
              update({ completionSound: value })
              previewCompletionSound(value, settings.volume)
            }}
          >
            {COMPLETION_SOUND_OPTIONS.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>
          <Button
            type="button"
            disabled={soundOff || settings.volume === 0}
            onClick={() => previewCompletionSound(settings.completionSound, settings.volume)}
          >
            <Volume2 className="h-4 w-4" aria-hidden="true" />
            {t('sound.preview')}
          </Button>
        </div>
      </div>

      <div className="max-w-xs space-y-1.5">
        <label htmlFor="sound-volume">
          {t('sound.volume')} <span className="font-normal text-ink-soft">%{settings.volume}</span>
        </label>
        <input
          id="sound-volume"
          type="range"
          min={0}
          max={100}
          step={5}
          value={settings.volume}
          onChange={(event) => update({ volume: clampVolume(event.target.value) })}
          onPointerUp={() => previewCompletionSound(settings.completionSound, settings.volume)}
          onKeyUp={() => previewCompletionSound(settings.completionSound, settings.volume)}
        />
      </div>

      <label className="flex items-center gap-2 font-normal">
        <input
          type="checkbox"
          checked={settings.nudgeSound}
          onChange={(event) => update({ nudgeSound: event.target.checked })}
        />
        {t('sound.nudge')}
      </label>

      <p className="muted">{t('sound.deviceOnly')}</p>
    </section>
  )
}
