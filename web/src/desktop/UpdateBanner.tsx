import { X } from 'lucide-react'
import { Button } from '../ui/Button'
import {
  UPDATE_MANUAL_FALLBACK_TEXT,
  UPDATE_TIMER_ACTIVE_REASON,
  useDesktopUpdater,
} from './useUpdater'
import { t } from '../i18n'

export function UpdateBanner() {
  const {
    status,
    availableUpdate,
    progress,
    error,
    isInstalling,
    isTimerActive,
    bannerVisible,
    dismissBanner,
    installUpdate,
  } = useDesktopUpdater()

  if (!bannerVisible || !availableUpdate) return null

  const progressLabel = status === 'installing'
    ? t('update.installing')
    : progress?.percent !== null && progress?.percent !== undefined
      ? t('update.downloadingPercent', { percent: progress.percent })
      : t('update.downloading')

  return (
    <div
      role={status === 'install-error' ? 'alert' : 'status'}
      aria-live="polite"
      className="mb-6 space-y-2 rounded-[8px] border border-line bg-surface px-4 py-3 text-[0.875rem] text-ink"
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="font-semibold">
          {t('update.ready', { version: availableUpdate.version })}
        </p>
        <div className="flex items-center gap-2">
          <Button
            variant="primary"
            disabled={isTimerActive || isInstalling}
            onClick={() => { void installUpdate() }}
          >
            {isInstalling ? progressLabel : t('update.install')}
          </Button>
          {!isInstalling && (
            <button
              type="button"
              onClick={dismissBanner}
              aria-label={t('update.dismiss')}
              className="inline-flex min-h-9 min-w-9 shrink-0 items-center justify-center rounded-[8px] text-ink-soft hover:text-ink"
            >
              <X className="h-4 w-4" aria-hidden="true" />
            </button>
          )}
        </div>
      </div>

      {isTimerActive && !isInstalling && (
        <p className="muted">{UPDATE_TIMER_ACTIVE_REASON}</p>
      )}

      {status === 'install-error' && (
        <div className="space-y-1">
          {error && <p className="error">{error}</p>}
          <p className="muted">{UPDATE_MANUAL_FALLBACK_TEXT}</p>
        </div>
      )}
    </div>
  )
}
