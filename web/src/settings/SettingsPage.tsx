import { ChevronRight } from 'lucide-react'
import { useMemo, useState, type FormEvent } from 'react'
import { Link } from 'react-router'
import { getErrorMessage } from '../api/client'
import { defaultUserSettings, type UserSettings } from '../api/phase1'
import { usePutSettingsMutation, useSettingsQuery } from '../api/queries'
import { useAuth } from '../auth/AuthProvider'
import { DEFAULT_TIME_ZONE } from '../lib/date'
import { isNativeApp } from '../native'
import { useNotice } from '../shell/NoticeContext'
import { Button } from '../ui/Button'
import { TextField } from '../ui/TextField'
import { DesktopSection } from './DesktopSection'
import { LanguageSection } from './LanguageSection'
import { SoundSection } from './SoundSection'
import { TagsSection } from './TagsSection'
import { ThemeSection } from './ThemeSection'
import { t } from '../i18n'

function getTimeZoneOptions(currentTimeZone: string): string[] {
  let zones: string[]
  if (typeof Intl !== 'undefined' && typeof Intl.supportedValuesOf === 'function') {
    zones = Intl.supportedValuesOf('timeZone')
  } else {
    zones = [DEFAULT_TIME_ZONE, 'UTC']
  }

  const set = new Set(zones)
  set.add(DEFAULT_TIME_ZONE)
  if (currentTimeZone) set.add(currentTimeZone)
  return Array.from(set)
}

function SettingsForm({ initial }: { initial: UserSettings }) {
  const { showNotice } = useNotice()
  const putSettings = usePutSettingsMutation()

  const [focusMinutes, setFocusMinutes] = useState(String(initial.focusMinutes))
  const [shortBreakMinutes, setShortBreakMinutes] = useState(String(initial.shortBreakMinutes))
  const [longBreakMinutes, setLongBreakMinutes] = useState(String(initial.longBreakMinutes))
  const [longBreakEvery, setLongBreakEvery] = useState(String(initial.longBreakEvery))
  const [weeklyGoalHours, setWeeklyGoalHours] = useState(String(initial.weeklyGoalHours))
  const [timeZone, setTimeZone] = useState(initial.timeZone || DEFAULT_TIME_ZONE)

  const timeZones = useMemo(() => getTimeZoneOptions(timeZone), [timeZone])

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (putSettings.isPending) return

    putSettings.mutate(
      {
        focusMinutes: Number(focusMinutes),
        shortBreakMinutes: Number(shortBreakMinutes),
        longBreakMinutes: Number(longBreakMinutes),
        longBreakEvery: Number(longBreakEvery),
        weeklyGoalHours: Number(weeklyGoalHours),
        timeZone,
      },
      {
        onSuccess: () => {
          showNotice(t('settings.saved'))
        },
      },
    )
  }

  return (
    <form onSubmit={handleSubmit} className="space-y-5">
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField
          id="settings-focus-minutes"
          label={t('settings.focusMinutes')}
          type="number"
          min={1}
          max={180}
          required
          value={focusMinutes}
          onChange={(event) => setFocusMinutes(event.target.value)}
        />
        <TextField
          id="settings-short-break-minutes"
          label={t('settings.shortBreakMinutes')}
          type="number"
          min={1}
          max={60}
          required
          value={shortBreakMinutes}
          onChange={(event) => setShortBreakMinutes(event.target.value)}
        />
        <TextField
          id="settings-long-break-minutes"
          label={t('settings.longBreakMinutes')}
          type="number"
          min={1}
          max={120}
          required
          value={longBreakMinutes}
          onChange={(event) => setLongBreakMinutes(event.target.value)}
        />
        <TextField
          id="settings-long-break-every"
          label={t('settings.longBreakEvery')}
          type="number"
          min={1}
          max={12}
          required
          value={longBreakEvery}
          onChange={(event) => setLongBreakEvery(event.target.value)}
        />
      </div>

      <div className="grid gap-4 sm:grid-cols-2">
        <TextField
          id="settings-weekly-goal-hours"
          label={t('settings.weeklyGoalHours')}
          type="number"
          min={1}
          max={168}
          required
          value={weeklyGoalHours}
          onChange={(event) => setWeeklyGoalHours(event.target.value)}
        />
        <div>
          <label htmlFor="settings-time-zone">{t('settings.timeZone')}</label>
          <select
            id="settings-time-zone"
            value={timeZone}
            onChange={(event) => setTimeZone(event.target.value)}
          >
            {timeZones.map((zone) => (
              <option key={zone} value={zone}>
                {zone}
              </option>
            ))}
          </select>
        </div>
      </div>

      {putSettings.isError && (
        <p role="alert" className="error">
          {getErrorMessage(putSettings.error, t('settings.saveFailed'))}
        </p>
      )}

      <div>
        <Button variant="primary" type="submit" disabled={putSettings.isPending}>
          {putSettings.isPending ? t('common.saving') : t('common.save')}
        </Button>
      </div>
    </form>
  )
}

export function SettingsPage() {
  const { user, signOut } = useAuth()
  const settings = useSettingsQuery()
  const [signingOut, setSigningOut] = useState(false)
  const [signOutError, setSignOutError] = useState('')

  async function handleSignOut() {
    if (signingOut) return
    setSigningOut(true)
    setSignOutError('')
    try {
      await signOut()
    } catch (error) {
      setSignOutError(getErrorMessage(error, t('settings.signOutFailed')))
    } finally {
      setSigningOut(false)
    }
  }

  const currentSettings = settings.data ?? defaultUserSettings
  const formKey = settings.data ? JSON.stringify(settings.data) : 'default'

  return (
    <div className="space-y-10">
      <header>
        <h1>{t('settings.title')}</h1>
      </header>

      <section aria-labelledby="timer-settings-title" className="space-y-4 border-b border-line pb-8">
        <h2 id="timer-settings-title">{t('settings.timerSection')}</h2>
        {settings.isPending && (
          <p role="status" className="muted">{t('settings.loading')}</p>
        )}
        {settings.isError && (
          <div role="alert" className="space-y-2">
            <p className="error">
              {getErrorMessage(settings.error, t('settings.loadFailed'))}
            </p>
            <Button onClick={() => { void settings.refetch() }}>{t('common.retry')}</Button>
          </div>
        )}
        {!settings.isPending && !settings.isError && (
          <SettingsForm key={formKey} initial={currentSettings} />
        )}
      </section>

      <ThemeSection />

      <LanguageSection />

      <SoundSection />

      <TagsSection />

      {isNativeApp() && <DesktopSection />}

      <section aria-labelledby="assistants-settings-title" className="space-y-3 border-b border-line pb-8">
        <h2 id="assistants-settings-title">{t('settings.assistants')}</h2>
        <div className="border-y border-line">
          <Link
            to="/settings/assistants"
            className="flex min-h-11 items-center justify-between gap-3 py-3 text-ink no-underline hover:text-hema"
          >
            <span className="font-semibold">
              {t('settings.assistants')}{' '}
              <span className="font-normal text-ink-soft">— Claude, ChatGPT, Claude Code</span>
            </span>
            <ChevronRight className="h-4 w-4 shrink-0 text-ink-soft" aria-hidden="true" />
          </Link>
        </div>
      </section>

      {user?.role === 'ADMIN' && (
        <section aria-labelledby="admin-settings-title" className="space-y-3 border-b border-line pb-8">
          <h2 id="admin-settings-title">{t('settings.admin')}</h2>
          <p>
            <Link to="/settings/invites">{t('settings.manageInvites')}</Link>
          </p>
        </section>
      )}

      <section aria-labelledby="account-settings-title" className="space-y-4">
        <h2 id="account-settings-title">{t('settings.account')}</h2>
        {user && (
          <p className="muted">
            {user.displayName} · {user.email}
          </p>
        )}
        <div className="space-y-2">
          <Button
            onClick={() => { void handleSignOut() }}
            disabled={signingOut}
            aria-describedby={signOutError ? 'logout-error' : undefined}
          >
            {signingOut ? t('settings.signingOut') : t('settings.signOut')}
          </Button>
          {signOutError && (
            <p className="error" id="logout-error" role="alert">
              {signOutError}
            </p>
          )}
        </div>
      </section>
    </div>
  )
}
