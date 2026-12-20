import { useState } from 'react'
import { getErrorMessage } from '../api/client'
import { defaultUserSettings, type UserSettings } from '../api/phase1'
import { useSettingsQuery } from '../api/queries'
import { t } from '../i18n'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'
import { SaveStatus } from './SaveStatus'
import { useAutoSaveSettings } from './useAutoSaveSettings'

type NumberKey = 'focusMinutes' | 'shortBreakMinutes' | 'longBreakMinutes' | 'longBreakEvery' | 'weeklyGoalHours'

interface FieldSpec {
  key: NumberKey
  label: string
  hint: string
  min: number
  max: number
}

const cycleFields = (): FieldSpec[] => [
  { key: 'focusMinutes', label: t('settings.focusMinutes'), hint: t('settings.focusMinutesHint'), min: 1, max: 180 },
  { key: 'shortBreakMinutes', label: t('settings.shortBreakMinutes'), hint: t('settings.shortBreakHint'), min: 1, max: 60 },
  { key: 'longBreakMinutes', label: t('settings.longBreakMinutes'), hint: t('settings.longBreakHint'), min: 1, max: 120 },
  { key: 'longBreakEvery', label: t('settings.longBreakEvery'), hint: t('settings.longBreakEveryHint'), min: 1, max: 12 },
]

const goalField = (): FieldSpec => ({
  key: 'weeklyGoalHours',
  label: t('settings.weeklyGoalHours'),
  hint: t('settings.weeklyGoalHint'),
  min: 1,
  max: 168,
})

const presets = () => [
  { id: 'classic', name: t('settings.preset.classic'), focusMinutes: 25, shortBreakMinutes: 5, longBreakMinutes: 15 },
  { id: 'deep', name: t('settings.preset.deep'), focusMinutes: 50, shortBreakMinutes: 10, longBreakMinutes: 20 },
  { id: 'long', name: t('settings.preset.long'), focusMinutes: 90, shortBreakMinutes: 20, longBreakMinutes: 30 },
] as const

function NumberRow({
  spec,
  value,
  first,
  onCommit,
}: {
  spec: FieldSpec
  value: number
  first: boolean
  onCommit: (value: number) => void
}) {
  const [draft, setDraft] = useState(String(value))
  const [error, setError] = useState('')
  const [lastValue, setLastValue] = useState(value)
  if (value !== lastValue) {
    // The saved value changed elsewhere (a preset, another device): show it.
    setLastValue(value)
    setDraft(String(value))
    setError('')
  }

  const id = `settings-${spec.key}`
  function commit() {
    const parsed = Number(draft)
    if (draft.trim() === '' || !Number.isInteger(parsed) || parsed < spec.min || parsed > spec.max) {
      setError(t('settings.outOfRange', { min: spec.min, max: spec.max }))
      return
    }
    setError('')
    onCommit(parsed)
  }

  return (
    <div className={`flex flex-wrap items-center gap-x-4 gap-y-2 px-[18px] py-3.5 ${first ? '' : 'border-t border-line'}`}>
      <div className="min-w-0 flex-1">
        <label htmlFor={id} className="text-[0.90625rem]">{spec.label}</label>
        <p id={`${id}-hint`} className="text-[0.8125rem] text-ink-soft">{spec.hint}</p>
        {error && <p id={`${id}-error`} role="alert" className="error mt-1">{error}</p>}
      </div>
      <input
        id={id}
        type="number"
        inputMode="numeric"
        min={spec.min}
        max={spec.max}
        value={draft}
        aria-invalid={error ? true : undefined}
        aria-describedby={error ? `${id}-hint ${id}-error` : `${id}-hint`}
        onChange={(event) => setDraft(event.target.value)}
        onBlur={commit}
        onKeyDown={(event) => {
          if (event.key === 'Enter') commit()
        }}
        className="!mt-0 !w-24 bg-ground text-center font-semibold tabular-nums"
      />
    </div>
  )
}

function CyclePreview({ settings }: { settings: UserSettings }) {
  const parts: { kind: 'focus' | 'break'; minutes: number }[] = []
  for (let i = 1; i <= settings.longBreakEvery; i++) {
    parts.push({ kind: 'focus', minutes: settings.focusMinutes })
    parts.push({ kind: 'break', minutes: i === settings.longBreakEvery ? settings.longBreakMinutes : settings.shortBreakMinutes })
  }
  const total = parts.reduce((sum, part) => sum + part.minutes, 0)
  const hours = Math.floor(total / 60)
  const minutes = total % 60
  return (
    <div className="space-y-2 border-t border-line px-[18px] pt-3.5 pb-4">
      <p className="text-[0.8125rem] font-semibold text-ink-soft">
        {t('settings.cyclePreview', { count: settings.longBreakEvery, hours, minutes })}
      </p>
      <div aria-hidden="true" className="flex h-3 gap-[3px]">
        {parts.map((part, index) => (
          <span
            key={index}
            style={{ flexGrow: part.minutes }}
            className={`rounded-[3px] ${part.kind === 'focus' ? 'bg-hema' : 'bg-sage'} ${part.kind === 'break' && index !== parts.length - 1 ? 'opacity-70' : ''}`}
          />
        ))}
      </div>
    </div>
  )
}

export function FocusSettings() {
  const settings = useSettingsQuery()
  const { save, status, error } = useAutoSaveSettings()
  const current = settings.data ?? defaultUserSettings

  return (
    <div className="space-y-5">
      <header className="flex items-start justify-between gap-3">
        <div className="space-y-1">
          <h2>{t('settings.cat.focus')}</h2>
          <p className="muted">{t('settings.syncedHint')}</p>
        </div>
        <SaveStatus status={status} />
      </header>

      {settings.isPending && <p role="status" className="muted">{t('settings.loading')}</p>}
      {settings.isError && (
        <div role="alert" className="space-y-2">
          <p className="error">{getErrorMessage(settings.error, t('settings.loadFailed'))}</p>
          <Button onClick={() => { void settings.refetch() }}>{t('common.retry')}</Button>
        </div>
      )}
      {status === 'error' && (
        <p role="alert" className="error">{getErrorMessage(error, t('settings.saveFailed'))}</p>
      )}

      {settings.isSuccess && (
        <>
          <div role="group" aria-label={t('settings.presets')} className="grid grid-cols-3 gap-3">
            {presets().map((preset) => {
              const active =
                current.focusMinutes === preset.focusMinutes
                && current.shortBreakMinutes === preset.shortBreakMinutes
                && current.longBreakMinutes === preset.longBreakMinutes
              return (
                <button
                  key={preset.id}
                  type="button"
                  aria-pressed={active}
                  onClick={() =>
                    save({
                      focusMinutes: preset.focusMinutes,
                      shortBreakMinutes: preset.shortBreakMinutes,
                      longBreakMinutes: preset.longBreakMinutes,
                    })
                  }
                  className={`card flex flex-col items-start gap-1 px-4 py-3.5 text-left ${active ? '!border-2 !border-hema' : 'm-px'}`}
                >
                  <span className="text-[1.25rem] font-bold tabular-nums">
                    {preset.focusMinutes} / {preset.shortBreakMinutes}
                  </span>
                  <span className="text-[0.8125rem] text-ink-soft">{preset.name}</span>
                </button>
              )
            })}
          </div>

          <Card padded={false}>
            {cycleFields().map((spec, index) => (
              <NumberRow
                key={spec.key}
                spec={spec}
                value={current[spec.key]}
                first={index === 0}
                onCommit={(value) => save({ [spec.key]: value })}
              />
            ))}
            <CyclePreview settings={current} />
          </Card>

          <Card padded={false}>
            <NumberRow
              spec={goalField()}
              value={current.weeklyGoalHours}
              first
              onCommit={(value) => save({ weeklyGoalHours: value })}
            />
          </Card>
        </>
      )}
    </div>
  )
}
