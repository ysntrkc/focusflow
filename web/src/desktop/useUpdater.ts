import {
  createContext,
  createElement,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react'
import type { TimerStatus } from '../api/timer'
import {
  checkForUpdate,
  downloadAndInstallUpdate,
  isNativeApp,
  relaunch,
  type UpdateDownloadProgress,
  type UpdateInfo,
} from '../native'
import { useTimer, useTimerCommands } from '../timer/TimerProvider'

export const UPDATE_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000
export const UPDATE_TIMER_ACTIVE_REASON =
  'Zamanlayıcı çalışırken veya duraklatılmışken güncelleme yüklenemez.'
export const UPDATE_MANUAL_FALLBACK_TEXT =
  'Yükleyiciyi GitHub sürüm sayfasından indirebilirsin.'

export type UpdaterStatus =
  | 'idle'
  | 'checking'
  | 'up-to-date'
  | 'available'
  | 'downloading'
  | 'installing'
  | 'check-error'
  | 'install-error'

export interface UpdateProgressState {
  downloadedBytes: number
  contentLength: number | null
  percent: number | null
}

export interface DesktopUpdaterState {
  status: UpdaterStatus
  availableUpdate: UpdateInfo | null
  progress: UpdateProgressState | null
  error: string | null
  isInstalling: boolean
  isTimerActive: boolean
  bannerVisible: boolean
  dismissBanner: () => void
  installUpdate: () => Promise<void>
  checkNow: () => Promise<void>
}

export interface UseUpdaterOptions {
  timerStatus: TimerStatus | undefined
  setStartBlocked: (blocked: boolean) => void
}

function getUnknownErrorMessage(error: unknown, fallback: string): string {
  if (typeof error === 'string' && error.trim()) return error.trim()
  if (error instanceof Error && error.message.trim()) return error.message.trim()
  return fallback
}

export function useUpdater({
  timerStatus,
  setStartBlocked,
}: UseUpdaterOptions): DesktopUpdaterState {
  const isTimerActive = timerStatus === 'RUNNING' || timerStatus === 'PAUSED'

  const [status, setStatus] = useState<UpdaterStatus>('idle')
  const [availableUpdate, setAvailableUpdate] = useState<UpdateInfo | null>(null)
  const [progress, setProgress] = useState<UpdateProgressState | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [dismissedVersion, setDismissedVersion] = useState<string | null>(null)
  const [installErrorVisibleInBanner, setInstallErrorVisibleInBanner] = useState(false)

  const mountedRef = useRef(true)
  const isTimerActiveRef = useRef(isTimerActive)
  const isInstallingRef = useRef(false)
  const isCheckingRef = useRef(false)
  const availableUpdateRef = useRef<UpdateInfo | null>(null)
  const setStartBlockedRef = useRef(setStartBlocked)

  isTimerActiveRef.current = isTimerActive
  availableUpdateRef.current = availableUpdate
  setStartBlockedRef.current = setStartBlocked

  useEffect(() => {
    mountedRef.current = true
    return () => {
      mountedRef.current = false
      if (isInstallingRef.current) {
        isInstallingRef.current = false
        setStartBlockedRef.current(false)
      }
    }
  }, [])

  const checkNow = useCallback(async () => {
    if (!isNativeApp() || isInstallingRef.current || isCheckingRef.current) return
    isCheckingRef.current = true
    setStatus((prev) => (prev === 'available' ? prev : 'checking'))
    setError(null)
    try {
      const update = await checkForUpdate()
      if (!mountedRef.current) return
      if (update) {
        setAvailableUpdate(update)
        setStatus('available')
      } else {
        setAvailableUpdate(null)
        setStatus('up-to-date')
      }
    } catch (err: unknown) {
      if (!mountedRef.current) return
      setError(getUnknownErrorMessage(err, 'Güncelleme kontrol edilemedi.'))
      setStatus((prev) => (prev === 'available' ? prev : 'check-error'))
    } finally {
      isCheckingRef.current = false
    }
  }, [])

  useEffect(() => {
    if (!isNativeApp()) return
    void checkNow()
    const intervalId = window.setInterval(() => {
      void checkNow()
    }, UPDATE_CHECK_INTERVAL_MS)
    return () => {
      window.clearInterval(intervalId)
    }
  }, [checkNow])

  const dismissBanner = useCallback(() => {
    if (availableUpdateRef.current) {
      setDismissedVersion(availableUpdateRef.current.version)
    }
    setInstallErrorVisibleInBanner(false)
  }, [])

  const installUpdate = useCallback(async () => {
    if (!isNativeApp() || isInstallingRef.current || !availableUpdateRef.current) return
    if (isTimerActiveRef.current) return

    isInstallingRef.current = true
    setStartBlockedRef.current(true)
    setError(null)
    setInstallErrorVisibleInBanner(false)
    setStatus('downloading')
    setProgress({ downloadedBytes: 0, contentLength: null, percent: null })

    let totalBytes: number | null = null
    let downloadedBytes = 0

    const handleProgress = (event: UpdateDownloadProgress) => {
      if (!mountedRef.current) return
      if (event.event === 'Started') {
        totalBytes =
          typeof event.contentLength === 'number' && event.contentLength > 0
            ? event.contentLength
            : null
        downloadedBytes = 0
        setProgress({
          downloadedBytes: 0,
          contentLength: totalBytes,
          percent: totalBytes ? 0 : null,
        })
      } else if (event.event === 'Progress') {
        downloadedBytes += event.chunkLength
        const percent = totalBytes
          ? Math.min(100, Math.round((downloadedBytes / totalBytes) * 100))
          : null
        setProgress({ downloadedBytes, contentLength: totalBytes, percent })
      } else if (event.event === 'Finished') {
        setProgress({
          downloadedBytes,
          contentLength: totalBytes,
          percent: totalBytes ? 100 : null,
        })
        if (!isTimerActiveRef.current) {
          setStatus('installing')
        }
      }
    }

    try {
      const outcome = await downloadAndInstallUpdate({
        onProgress: handleProgress,
        // Re-check timer state right after download completes, before invoking install.
        canInstall: () => !isTimerActiveRef.current,
      })

      if (outcome === 'aborted') {
        isInstallingRef.current = false
        setStartBlockedRef.current(false)
        if (mountedRef.current) {
          setProgress(null)
          setStatus('available')
        }
        return
      }

      await relaunch()
    } catch (err: unknown) {
      isInstallingRef.current = false
      setStartBlockedRef.current(false)
      if (mountedRef.current) {
        setProgress(null)
        setError(getUnknownErrorMessage(err, 'Güncelleme yüklenemedi.'))
        setStatus('install-error')
        setInstallErrorVisibleInBanner(true)
      }
    }
  }, [])

  const isInstalling = status === 'downloading' || status === 'installing'
  const bannerVisible = Boolean(
    isNativeApp()
    && availableUpdate
    && (
      (dismissedVersion !== availableUpdate.version
        && (status === 'available' || status === 'downloading' || status === 'installing'))
      || (status === 'install-error' && installErrorVisibleInBanner)
    ),
  )

  return useMemo(
    () => ({
      status,
      availableUpdate,
      progress,
      error,
      isInstalling,
      isTimerActive,
      bannerVisible,
      dismissBanner,
      installUpdate,
      checkNow,
    }),
    [
      status,
      availableUpdate,
      progress,
      error,
      isInstalling,
      isTimerActive,
      bannerVisible,
      dismissBanner,
      installUpdate,
      checkNow,
    ],
  )
}

const DEFAULT_UPDATER_STATE: DesktopUpdaterState = {
  status: 'idle',
  availableUpdate: null,
  progress: null,
  error: null,
  isInstalling: false,
  isTimerActive: false,
  bannerVisible: false,
  dismissBanner: () => undefined,
  installUpdate: () => Promise.resolve(),
  checkNow: () => Promise.resolve(),
}

const DesktopUpdaterContext = createContext<DesktopUpdaterState>(DEFAULT_UPDATER_STATE)

export const DesktopUpdaterProvider = DesktopUpdaterContext.Provider

export function TimerBoundDesktopUpdaterProvider({ children }: { children: ReactNode }) {
  const { snapshot } = useTimer()
  const { setStartBlocked } = useTimerCommands()
  const updater = useUpdater({
    timerStatus: snapshot?.status,
    setStartBlocked,
  })
  return createElement(DesktopUpdaterContext.Provider, { value: updater }, children)
}

export function useDesktopUpdater(): DesktopUpdaterState {
  return useContext(DesktopUpdaterContext)
}
