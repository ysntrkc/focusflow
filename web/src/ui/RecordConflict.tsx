import type { ReactNode } from 'react'
import { Button } from './Button'
import { t } from '../i18n'

export function RecordConflict({ children, onLoadServer, onSaveDraft }: {
  children?: ReactNode
  onLoadServer?: () => void
  onSaveDraft?: () => void
}) {
  return (
    <div className="space-y-3 rounded-[8px] border border-line bg-ground p-3 text-[0.875rem]">
      <p role="alert" className="font-semibold text-ink">{t('common.recordConflict.title')}</p>
      {children}
      <div className="flex flex-wrap gap-2">
        <Button disabled={!onLoadServer} onClick={onLoadServer}>{t('common.recordConflict.loadServer')}</Button>
        <Button disabled={!onSaveDraft} onClick={onSaveDraft}>{t('common.recordConflict.saveMine')}</Button>
      </div>
    </div>
  )
}
