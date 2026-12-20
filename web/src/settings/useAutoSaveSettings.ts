import { useQueryClient } from '@tanstack/react-query'
import { useCallback, useRef, useState } from 'react'
import { defaultUserSettings, type UserSettings } from '../api/phase1'
import { queryKeys, usePutSettingsMutation } from '../api/queries'

export type AutoSaveStatus = 'idle' | 'saving' | 'saved' | 'error'

/**
 * Saves a partial change of the synced settings at once. The PUT replaces the whole record, so
 * each change is merged over the latest intended copy (kept in the query cache straight away) and
 * saves run one at a time: a change made while a save is in flight goes out after it, never as a
 * second request built from stale data.
 */
export function useAutoSaveSettings() {
  const queryClient = useQueryClient()
  const put = usePutSettingsMutation()
  const [saved, setSaved] = useState(false)
  const pending = useRef<UserSettings | null>(null)
  const running = useRef(false)

  const save = useCallback(
    (patch: Partial<UserSettings>) => {
      const base = queryClient.getQueryData<UserSettings>(queryKeys.settings) ?? defaultUserSettings
      const next = { ...base, ...patch }
      const changed = (Object.keys(patch) as (keyof UserSettings)[]).some((key) => base[key] !== next[key])
      if (!changed) return
      queryClient.setQueryData(queryKeys.settings, next)
      setSaved(false)
      pending.current = next
      if (running.current) return
      running.current = true
      void (async () => {
        try {
          while (pending.current) {
            const body = pending.current
            pending.current = null
            await put.mutateAsync(body)
            // The response of an older save must not hide a newer change still waiting to go out.
            if (pending.current) queryClient.setQueryData(queryKeys.settings, pending.current)
          }
          setSaved(true)
        } catch {
          pending.current = null
          void queryClient.invalidateQueries({ queryKey: queryKeys.settings })
        } finally {
          running.current = false
        }
      })()
    },
    [queryClient, put],
  )

  const status: AutoSaveStatus = put.isPending ? 'saving' : put.isError ? 'error' : saved ? 'saved' : 'idle'
  return { save, status, error: put.error }
}
