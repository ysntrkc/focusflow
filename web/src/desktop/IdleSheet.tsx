import { useEffect, useRef } from 'react'
import { defaultUserSettings } from '../api/phase1'
import { useSettingsQuery } from '../api/queries'
import { formatTimeInTimeZone } from '../lib/date'
import { Button } from '../ui/Button'
import { Sheet } from '../ui/Sheet'
import { useIdleQueue } from './useIdleQueue'

export function IdleSheet() {
  const settingsQuery = useSettingsQuery()
  const timeZone = settingsQuery.data?.timeZone ?? defaultUserSettings.timeZone
  const {
    current,
    queuedCount,
    step,
    canExclude,
    isSubmitting,
    keepCurrent,
    excludeCurrent,
    acknowledgeFallback,
  } = useIdleQueue()

  const sayButtonRef = useRef<HTMLButtonElement>(null)
  const okButtonRef = useRef<HTMLButtonElement>(null)

  useEffect(() => {
    if (!current) return
    if (step === 'fallback') {
      okButtonRef.current?.focus()
    } else {
      sayButtonRef.current?.focus()
    }
  }, [current, step])

  const handleClose = () => {
    if (isSubmitting) return
    if (step === 'fallback') {
      acknowledgeFallback()
    } else {
      keepCurrent()
    }
  }

  const fromLabel = current ? formatTimeInTimeZone(current.fromIso, timeZone) : ''
  const toLabel = current ? formatTimeInTimeZone(current.toIso, timeZone) : ''

  return (
    <Sheet open={current !== null} title="Boşta geçen süre" onClose={handleClose}>
      {current && step === 'prompt' && (
        <div className="space-y-5">
          <p className="text-[1rem] text-ink">
            {`${current.minutes} dk yoktun (${fromLabel}\u2013${toLabel}). Bu süre sayılsın mı?`}
          </p>

          {!canExclude && (
            <p role="status" className="muted">
              Bağlantı gelince çıkarabilirsin
            </p>
          )}

          {queuedCount > 1 && (
            <p className="muted">
              Bekleyen {queuedCount - 1} aralık daha var.
            </p>
          )}

          <div className="flex flex-wrap items-center gap-3">
            <Button
              ref={sayButtonRef}
              variant="primary"
              autoFocus
              disabled={isSubmitting}
              onClick={keepCurrent}
            >
              Say
            </Button>
            <Button
              disabled={!canExclude || isSubmitting}
              onClick={() => { void excludeCurrent() }}
            >
              {isSubmitting ? 'Çıkarılıyor…' : 'Çıkar'}
            </Button>
          </div>
        </div>
      )}

      {current && step === 'fallback' && (
        <div className="space-y-5">
          <p className="text-[1rem] text-ink">
            Bu oturumu Geçmiş&apos;ten düzeltebilirsin
          </p>

          <div>
            <Button
              ref={okButtonRef}
              variant="primary"
              autoFocus
              onClick={acknowledgeFallback}
            >
              Tamam
            </Button>
          </div>
        </div>
      )}
    </Sheet>
  )
}
