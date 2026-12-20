import { useEffect, useState } from 'react'
import {
  IDLE_THRESHOLD_OPTIONS,
  parseIdleThresholdOption,
  readIdleThresholdMinutes,
  serializeIdleThresholdOption,
  syncIdleThresholdToNative,
  writeIdleThresholdMinutes,
  type IdleThresholdMinutes,
} from '../desktop/idleSettings'
import {
  UPDATE_MANUAL_FALLBACK_TEXT,
  UPDATE_TIMER_ACTIVE_REASON,
  useDesktopUpdater,
} from '../desktop/useUpdater'
import {
  DEFAULT_SHORTCUTS,
  getAppVersion,
  getShortcutError,
  getShortcuts,
  isAutostartEnabled,
  isNativeApp,
  onShortcutError,
  setAutostart,
  setShortcuts,
  type ShortcutPair,
} from '../native'
import { Button } from '../ui/Button'
import {
  formatShortcutDisplay,
  formatShortcutSaveError,
  recordShortcutKeyEvent,
} from './shortcuts'

type ShortcutSlot = keyof ShortcutPair

const SHORTCUT_LABELS: Record<ShortcutSlot, string> = {
  toggle: 'Odak başlat / duraklat',
  capture: 'Hızlı ekle',
}

export function DesktopSection() {
  const updater = useDesktopUpdater()

  const [idleThreshold, setIdleThreshold] = useState<IdleThresholdMinutes>(readIdleThresholdMinutes)
  const [idleError, setIdleError] = useState('')

  const [autostart, setAutostartState] = useState(false)
  const [autostartLoaded, setAutostartLoaded] = useState(false)
  const [autostartPending, setAutostartPending] = useState(false)
  const [autostartError, setAutostartError] = useState('')

  const [shortcuts, setShortcutsState] = useState<ShortcutPair>(DEFAULT_SHORTCUTS)
  const [recordingSlot, setRecordingSlot] = useState<ShortcutSlot | null>(null)
  const [shortcutSavePending, setShortcutSavePending] = useState(false)
  const [shortcutEditError, setShortcutEditError] = useState('')
  const [storedShortcutError, setStoredShortcutError] = useState<string | null>(null)

  const [appVersion, setAppVersion] = useState<string | null>(null)

  useEffect(() => {
    if (!isNativeApp()) return
    let active = true

    void getShortcuts()
      .then((pair) => {
        if (active && pair && typeof pair.toggle === 'string' && typeof pair.capture === 'string') {
          setShortcutsState(pair)
        }
      })
      .catch(() => undefined)

    void getShortcutError()
      .then((message) => {
        if (active) setStoredShortcutError(message)
      })
      .catch(() => undefined)

    void isAutostartEnabled()
      .then((enabled) => {
        if (active) {
          setAutostartState(enabled)
          setAutostartLoaded(true)
        }
      })
      .catch(() => {
        if (active) setAutostartLoaded(true)
      })

    void getAppVersion()
      .then((version) => {
        if (active) setAppVersion(version)
      })
      .catch(() => undefined)

    const unsubscribeError = onShortcutError((message) => {
      if (active) setStoredShortcutError(message)
    })

    return () => {
      active = false
      unsubscribeError()
    }
  }, [])

  useEffect(() => {
    if (!recordingSlot) return

    function handleKeyDown(event: KeyboardEvent) {
      event.preventDefault()
      event.stopPropagation()

      const recorded = recordShortcutKeyEvent(event)
      if (recorded.kind === 'ignore') return
      if (recorded.kind === 'cancel') {
        setRecordingSlot(null)
        setShortcutEditError('')
        return
      }
      if (recorded.kind === 'invalid') {
        setShortcutEditError(recorded.error)
        return
      }

      const slot = recordingSlot
      if (!slot) return
      const nextPair: ShortcutPair = { ...shortcuts, [slot]: recorded.accelerator }
      setRecordingSlot(null)
      setShortcutEditError('')
      setShortcutSavePending(true)

      void setShortcuts(nextPair)
        .then(() => {
          setShortcutsState(nextPair)
          setStoredShortcutError(null)
        })
        .catch((error: unknown) => {
          setShortcutEditError(formatShortcutSaveError(error))
          void getShortcutError()
            .then((message) => setStoredShortcutError(message))
            .catch(() => undefined)
        })
        .finally(() => {
          setShortcutSavePending(false)
        })
    }

    window.addEventListener('keydown', handleKeyDown, true)
    return () => {
      window.removeEventListener('keydown', handleKeyDown, true)
    }
  }, [recordingSlot, shortcuts])

  if (!isNativeApp()) return null

  async function handleIdleThresholdChange(rawValue: string) {
    const next = parseIdleThresholdOption(rawValue)
    setIdleThreshold(next)
    setIdleError('')
    writeIdleThresholdMinutes(next)
    try {
      await syncIdleThresholdToNative(next)
    } catch {
      setIdleError('Boşta kalma süresi uygulanamadı.')
    }
  }

  async function handleAutostartToggle(next: boolean) {
    if (autostartPending) return
    const previous = autostart
    setAutostartState(next)
    setAutostartPending(true)
    setAutostartError('')
    try {
      await setAutostart(next)
    } catch {
      setAutostartState(previous)
      setAutostartError('Oturum açılış ayarı güncellenemedi.')
    } finally {
      setAutostartPending(false)
    }
  }

  async function handleResetShortcuts() {
    if (shortcutSavePending) return
    setRecordingSlot(null)
    setShortcutEditError('')
    setShortcutSavePending(true)
    try {
      await setShortcuts(DEFAULT_SHORTCUTS)
      setShortcutsState({ ...DEFAULT_SHORTCUTS })
      setStoredShortcutError(null)
    } catch (error: unknown) {
      setShortcutEditError(formatShortcutSaveError(error))
      void getShortcutError()
        .then((message) => setStoredShortcutError(message))
        .catch(() => undefined)
    } finally {
      setShortcutSavePending(false)
    }
  }

  const isDefaultShortcuts =
    shortcuts.toggle === DEFAULT_SHORTCUTS.toggle
    && shortcuts.capture === DEFAULT_SHORTCUTS.capture

  const progressLabel = updater.status === 'installing'
    ? 'Güncelleme yükleniyor…'
    : updater.progress?.percent !== null && updater.progress?.percent !== undefined
      ? `İndiriliyor… %${updater.progress.percent}`
      : 'İndiriliyor…'

  return (
    <section aria-labelledby="desktop-settings-title" className="space-y-6 border-b border-line pb-8">
      <h2 id="desktop-settings-title">Masaüstü</h2>

      {storedShortcutError && (
        <div
          role="alert"
          className="rounded-[8px] border border-danger/40 bg-surface px-4 py-3 text-[0.875rem] text-ink"
        >
          Genel kısayollar kaydedilemedi: {storedShortcutError}
        </div>
      )}

      <div className="max-w-xs space-y-1.5">
        <label htmlFor="desktop-idle-threshold">Boşta kalma süresi</label>
        <select
          id="desktop-idle-threshold"
          value={serializeIdleThresholdOption(idleThreshold)}
          onChange={(event) => { void handleIdleThresholdChange(event.target.value) }}
        >
          {IDLE_THRESHOLD_OPTIONS.map((option) => (
            <option key={option.value} value={option.value}>
              {option.label}
            </option>
          ))}
        </select>
        <p className="muted">
          Odak sırasında bu süre boyunca giriş olmazsa döndüğünde sorulur.
        </p>
        {idleError && (
          <p role="alert" className="error">
            {idleError}
          </p>
        )}
      </div>

      <div className="space-y-1.5">
        <div className="flex items-center justify-between gap-4 rounded-[8px] border border-line bg-surface px-4 py-3">
          <div>
            <label htmlFor="desktop-autostart" className="cursor-pointer">
              Oturum açıldığında başlat
            </label>
            <p className="muted">Uygulama sistem açılışında bildirim alanında gizli başlar.</p>
          </div>
          <input
            id="desktop-autostart"
            type="checkbox"
            role="switch"
            aria-checked={autostart}
            checked={autostart}
            disabled={!autostartLoaded || autostartPending}
            onChange={(event) => { void handleAutostartToggle(event.target.checked) }}
            className="h-5 w-5 shrink-0 cursor-pointer"
          />
        </div>
        {autostartError && (
          <p role="alert" className="error">
            {autostartError}
          </p>
        )}
      </div>

      <div className="space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="text-[1rem] font-semibold text-ink">Genel kısayollar</h3>
          <Button
            variant="ghost"
            disabled={shortcutSavePending || isDefaultShortcuts}
            onClick={() => { void handleResetShortcuts() }}
          >
            Varsayılana dön
          </Button>
        </div>

        <div className="divide-y divide-line rounded-[8px] border border-line bg-surface">
          {(['toggle', 'capture'] as const).map((slot) => {
            const isRecording = recordingSlot === slot
            return (
              <div key={slot} className="flex flex-wrap items-center justify-between gap-3 px-4 py-3">
                <div className="min-w-0">
                  <p className="text-[0.875rem] font-semibold text-ink">
                    {SHORTCUT_LABELS[slot]}
                  </p>
                  {isRecording ? (
                    <p role="status" className="muted">
                      Yeni tuş kombinasyonuna bas (Esc ile iptal)
                    </p>
                  ) : (
                    <p className="duration-num text-[0.875rem] text-ink-soft">
                      {formatShortcutDisplay(shortcuts[slot])}
                    </p>
                  )}
                </div>
                <Button
                  disabled={shortcutSavePending}
                  onClick={() => {
                    setShortcutEditError('')
                    setRecordingSlot(isRecording ? null : slot)
                  }}
                >
                  {isRecording ? 'İptal' : 'Değiştir'}
                </Button>
              </div>
            )
          })}
        </div>

        {shortcutEditError && (
          <p role="alert" className="error">
            {shortcutEditError}
          </p>
        )}
      </div>

      <div className="space-y-2 border-t border-line pt-4">
        <p className="text-[0.875rem] font-semibold text-ink">
          {appVersion ? `Sürüm ${appVersion}` : 'Uygulama sürümü'}
        </p>

        {updater.status === 'checking' && (
          <p role="status" className="muted">
            Güncellemeler kontrol ediliyor…
          </p>
        )}

        {(updater.status === 'idle' || updater.status === 'up-to-date') && (
          <div className="flex flex-wrap items-center gap-3">
            <p className="muted">Uygulama güncel.</p>
            <Button variant="ghost" onClick={() => { void updater.checkNow() }}>
              Güncellemeleri kontrol et
            </Button>
          </div>
        )}

        {updater.status === 'check-error' && (
          <div className="flex flex-wrap items-center gap-3">
            <p role="status" className="muted">
              Güncelleme kontrol edilemedi.
            </p>
            <Button variant="ghost" onClick={() => { void updater.checkNow() }}>
              Tekrar dene
            </Button>
          </div>
        )}

        {updater.availableUpdate && (
          updater.status === 'available'
          || updater.status === 'downloading'
          || updater.status === 'installing'
        ) && (
          <div className="space-y-2">
            <div className="flex flex-wrap items-center gap-3">
              <p className="text-[0.875rem] font-semibold text-ink">
                {`Sürüm ${updater.availableUpdate.version} hazır — Yükle ve yeniden başlat`}
              </p>
              <Button
                variant="primary"
                disabled={updater.isTimerActive || updater.isInstalling}
                onClick={() => { void updater.installUpdate() }}
              >
                {updater.isInstalling ? progressLabel : 'Yükle ve yeniden başlat'}
              </Button>
            </div>
            {updater.isTimerActive && !updater.isInstalling && (
              <p className="muted">{UPDATE_TIMER_ACTIVE_REASON}</p>
            )}
          </div>
        )}

        {updater.status === 'install-error' && (
          <div role="alert" className="space-y-1.5">
            {updater.error && <p className="error">{updater.error}</p>}
            <p className="muted">{UPDATE_MANUAL_FALLBACK_TEXT}</p>
            {updater.availableUpdate && (
              <Button
                disabled={updater.isTimerActive || updater.isInstalling}
                onClick={() => { void updater.installUpdate() }}
              >
                Tekrar dene
              </Button>
            )}
          </div>
        )}
      </div>
    </section>
  )
}
