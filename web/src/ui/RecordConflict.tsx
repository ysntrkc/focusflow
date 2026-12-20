import type { ReactNode } from 'react'
import { Button } from './Button'

export function RecordConflict({ children, onLoadServer, onSaveDraft }: {
  children?: ReactNode
  onLoadServer?: () => void
  onSaveDraft?: () => void
}) {
  return (
    <div className="space-y-3 rounded-[8px] border border-line bg-ground p-3 text-[0.875rem]">
      <p role="alert" className="font-semibold text-ink">Bu kayıt başka yerde değişti</p>
      {children}
      <div className="flex flex-wrap gap-2">
        <Button disabled={!onLoadServer} onClick={onLoadServer}>Sunucudaki hâli yükle</Button>
        <Button disabled={!onSaveDraft} onClick={onSaveDraft}>Benimkini kaydet</Button>
      </div>
    </div>
  )
}
