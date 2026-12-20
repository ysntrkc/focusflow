import { getVersion } from '@tauri-apps/api/app'
import { invoke } from '@tauri-apps/api/core'
import { listen, type UnlistenFn } from '@tauri-apps/api/event'
import { getCurrentWindow } from '@tauri-apps/api/window'
import { disable as disableAutostart, enable as enableAutostart, isEnabled as isAutostartEnabledPlugin } from '@tauri-apps/plugin-autostart'
import { writeText } from '@tauri-apps/plugin-clipboard-manager'
import {
  isPermissionGranted,
  requestPermission,
  sendNotification as sendTauriNotification,
} from '@tauri-apps/plugin-notification'
import { openUrl } from '@tauri-apps/plugin-opener'
import { relaunch as relaunchApp } from '@tauri-apps/plugin-process'
import { check as checkUpdate, type Update } from '@tauri-apps/plugin-updater'
import type { MenuAction, NativeBridge, ShortcutAction, ShortcutPair, TrayAction } from './types'
import { t } from '../i18n'

const TRAY_ACTIONS = new Set<TrayAction>([
  'start-focus',
  'pause',
  'resume',
  'skip-break',
  'capture',
])

const SHORTCUT_ACTIONS = new Set<ShortcutAction>(['toggle', 'capture'])

const MENU_ACTIONS = new Set<MenuAction>(['settings'])

let pendingUpdate: Update | null = null
let pendingUpdateDownloaded = false

function clearPendingUpdate(closeExisting: boolean): void {
  const existing = pendingUpdate
  pendingUpdate = null
  pendingUpdateDownloaded = false
  if (closeExisting && existing) {
    void existing.close().catch(() => undefined)
  }
}

function subscribeEvent<T>(eventName: string, handler: (payload: T) => void): () => void {
  let active = true
  let unlisten: UnlistenFn | null = null

  void listen<T>(eventName, (event) => {
    if (active) {
      handler(event.payload)
    }
  })
    .then((fn) => {
      if (active) {
        unlisten = fn
      } else {
        fn()
      }
    })
    .catch(() => undefined)

  return () => {
    active = false
    if (unlisten) {
      unlisten()
      unlisten = null
    }
  }
}

export const tauriNative: NativeBridge = {
  secretGet: () => invoke<string | null>('secret_get'),
  secretSet: (token) => invoke<void>('secret_set', { token }),
  secretDelete: () => invoke<void>('secret_delete'),
  setTrayState: (state) => invoke<void>('tray_state', { state }),
  idleConfig: (thresholdSeconds) => invoke<void>('idle_config', { thresholdSeconds }),
  idleReset: () => invoke<void>('idle_reset'),
  getShortcuts: async () => {
    const result = await invoke<unknown>('shortcuts_get')
    if (
      result
      && typeof result === 'object'
      && typeof (result as Record<string, unknown>).toggle === 'string'
      && typeof (result as Record<string, unknown>).capture === 'string'
    ) {
      return result as ShortcutPair
    }
    return { toggle: 'CommandOrControl+Alt+Shift+F', capture: 'CommandOrControl+Alt+Shift+N' }
  },
  setShortcuts: (pair) => invoke<void>('shortcuts_set', { toggle: pair.toggle, capture: pair.capture }),
  toggleMini: () => invoke<void>('mini_toggle'),
  isAutostartEnabled: () => isAutostartEnabledPlugin(),
  setAutostart: (enabled) => (enabled ? enableAutostart() : disableAutostart()),
  checkForUpdate: async () => {
    const update = await checkUpdate()
    clearPendingUpdate(true)
    if (!update) return null
    pendingUpdate = update
    return {
      version: update.version,
      body: update.body ?? null,
      date: update.date ?? null,
    }
  },
  downloadAndInstallUpdate: async (options) => {
    const update = pendingUpdate
    if (!update) {
      throw new Error(t('common.noUpdateToInstall'))
    }
    if (!pendingUpdateDownloaded) {
      await update.download((event) => {
        if (event.event === 'Started') {
          options?.onProgress?.({ event: 'Started', contentLength: event.data.contentLength })
        } else if (event.event === 'Progress') {
          options?.onProgress?.({ event: 'Progress', chunkLength: event.data.chunkLength })
        } else {
          options?.onProgress?.({ event: 'Finished' })
        }
      })
      if (pendingUpdate !== update) {
        return 'aborted'
      }
      pendingUpdateDownloaded = true
    }
    if (options?.canInstall && !options.canInstall()) {
      return 'aborted'
    }
    await update.install()
    clearPendingUpdate(false)
    return 'installed'
  },
  relaunch: () => relaunchApp(),
  getAppVersion: () => getVersion().catch(() => null),
  openExternalUrl: (url) => openUrl(url),
  writeClipboardText: (text) => writeText(text),
  requestNotificationPermission: async () => {
    try {
      const granted = await isPermissionGranted()
      if (granted) return true
      const permission = await requestPermission()
      return permission === 'granted'
    } catch {
      return false
    }
  },
  sendNotification: async (title, body) => {
    try {
      let granted = await isPermissionGranted()
      if (!granted) {
        const permission = await requestPermission()
        granted = permission === 'granted'
      }
      if (granted) {
        sendTauriNotification({ title, body })
      }
    } catch {
      // Ignore notification errors in restricted desktop environments.
    }
  },
  isWindowFocused: async () => {
    try {
      return await getCurrentWindow().isFocused()
    } catch {
      return typeof document !== 'undefined' ? document.hasFocus() : true
    }
  },
  setWindowFullscreen: (fullscreen) => getCurrentWindow().setFullscreen(fullscreen),
  setWindowTheme: (theme) => getCurrentWindow().setTheme(theme),
  getShortcutError: () => invoke<string | null>('shortcut_error_get').catch(() => null),
  setLocale: (locale) => invoke('locale_set', { locale }),
  onTrayAction: (handler) =>
    subscribeEvent<unknown>('tray-action', (payload) => {
      if (typeof payload === 'string' && TRAY_ACTIONS.has(payload as TrayAction)) {
        handler(payload as TrayAction)
      }
    }),
  onShortcut: (handler) =>
    subscribeEvent<unknown>('shortcut', (payload) => {
      if (typeof payload === 'string' && SHORTCUT_ACTIONS.has(payload as ShortcutAction)) {
        handler(payload as ShortcutAction)
      }
    }),
  onMenuAction: (handler) =>
    subscribeEvent<unknown>('menu-action', (payload) => {
      if (typeof payload === 'string' && MENU_ACTIONS.has(payload as MenuAction)) {
        handler(payload as MenuAction)
      }
    }),
  onShortcutError: (handler) =>
    subscribeEvent<unknown>('shortcut-error', (payload) => {
      if (typeof payload === 'string' && payload.length > 0) {
        handler(payload)
      }
    }),
  onTimerEnded: (handler) =>
    subscribeEvent<unknown>('timer-ended', (payload) => {
      if (payload && typeof payload === 'object') {
        const record = payload as Record<string, unknown>
        handler({
          notified: typeof record.notified === 'boolean' ? record.notified : undefined,
          sessionId: typeof record.sessionId === 'string' ? record.sessionId : null,
          endsAtEpochMs: typeof record.endsAtEpochMs === 'number' ? record.endsAtEpochMs : null,
        })
      } else {
        handler({})
      }
    }),
  onFlowNudge: (handler) =>
    subscribeEvent<unknown>('flow-nudge', (payload) => {
      if (!payload || typeof payload !== 'object') return
      const record = payload as Record<string, unknown>
      if (
        typeof record.sessionId === 'string'
        && typeof record.thresholdMinutes === 'number'
        && Number.isFinite(record.thresholdMinutes)
      ) {
        handler({
          notified: typeof record.notified === 'boolean' ? record.notified : undefined,
          sessionId: record.sessionId,
          thresholdMinutes: record.thresholdMinutes,
        })
      }
    }),
  onIdleReturned: (handler) =>
    subscribeEvent<unknown>('idle-returned', (payload) => {
      if (!payload || typeof payload !== 'object') return
      const record = payload as Record<string, unknown>
      if (
        typeof record.sessionId === 'string'
        && typeof record.fromEpochMs === 'number'
        && Number.isFinite(record.fromEpochMs)
        && typeof record.toEpochMs === 'number'
        && Number.isFinite(record.toEpochMs)
      ) {
        handler({
          sessionId: record.sessionId,
          fromEpochMs: record.fromEpochMs,
          toEpochMs: record.toEpochMs,
        })
      }
    }),
  onWindowFullscreenChange: (handler) => {
    let active = true
    let unlisten: UnlistenFn | null = null
    let last: boolean | null = null
    const win = getCurrentWindow()

    // Tauri has no fullscreen event; the window resizes on every change, so ask after each resize
    // and report only real changes.
    const check = () => {
      void win.isFullscreen()
        .then((fullscreen) => {
          if (!active || fullscreen === last) return
          last = fullscreen
          handler(fullscreen)
        })
        .catch(() => undefined)
    }

    void win.onResized(check)
      .then((fn) => {
        if (active) {
          unlisten = fn
        } else {
          fn()
        }
      })
      .catch(() => undefined)
    check()

    return () => {
      active = false
      if (unlisten) {
        unlisten()
        unlisten = null
      }
    }
  },
  onWindowFocus: (handler) => {
    let active = true
    let unlisten: UnlistenFn | null = null
    let domFocusCleanup: (() => void) | null = null

    const attachDomFallback = () => {
      if (!active || domFocusCleanup) return
      const onDomFocus = () => {
        if (active) handler()
      }
      window.addEventListener('focus', onDomFocus)
      domFocusCleanup = () => {
        window.removeEventListener('focus', onDomFocus)
      }
    }

    try {
      void getCurrentWindow()
        .onFocusChanged(({ payload: focused }) => {
          if (active && focused) {
            handler()
          }
        })
        .then((fn) => {
          if (active) {
            unlisten = fn
          } else {
            fn()
          }
        })
        .catch(() => {
          attachDomFallback()
        })
    } catch {
      attachDomFallback()
    }

    return () => {
      active = false
      if (domFocusCleanup) {
        domFocusCleanup()
        domFocusCleanup = null
      }
      if (unlisten) {
        unlisten()
        unlisten = null
      }
    }
  },
  onSystemWake: (handler) =>
    subscribeEvent<unknown>('system-wake', () => {
      handler()
    }),
}
