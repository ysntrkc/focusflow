import { Check } from 'lucide-react'
import { t } from '../i18n'
import type { AutoSaveStatus } from './useAutoSaveSettings'

export function SaveStatus({ status }: { status: AutoSaveStatus }) {
  return (
    <p role="status" aria-live="polite" className="min-h-5 text-[0.8125rem] font-semibold">
      {status === 'saving' && <span className="text-ink-soft">{t('common.saving')}</span>}
      {status === 'saved' && (
        <span className="inline-flex items-center gap-1.5 text-sage">
          <Check className="size-3.5" strokeWidth={2.6} aria-hidden="true" />
          {t('settings.savedShort')}
        </span>
      )}
    </p>
  )
}
