import { useQueryClient } from '@tanstack/react-query'
import { useCallback, useState } from 'react'
import { defaultUserSettings, type UserSettings } from '../api/phase1'
import { queryKeys, usePutSettingsMutation } from '../api/queries'

export type AutoSaveStatus = 'idle' | 'saving' | 'saved' | 'error'

/** Saves a partial change of the synced settings at once, merged over the latest known copy. */
export function useAutoSaveSettings() {
  const queryClient = useQueryClient()
  const put = usePutSettingsMutation()
  const [saved, setSaved] = useState(false)

  const save = useCallback(
    (patch: Partial<UserSettings>) => {
      const base = queryClient.getQueryData<UserSettings>(queryKeys.settings) ?? defaultUserSettings
      const next = { ...base, ...patch }
      const changed = (Object.keys(patch) as (keyof UserSettings)[]).some((key) => base[key] !== next[key])
      if (!changed) return
      setSaved(false)
      put.mutate(next, { onSuccess: () => setSaved(true) })
    },
    [queryClient, put],
  )

  const status: AutoSaveStatus = put.isPending ? 'saving' : put.isError ? 'error' : saved ? 'saved' : 'idle'
  return { save, status, error: put.error }
}
