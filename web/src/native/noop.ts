import { DEFAULT_SHORTCUTS, type NativeBridge } from './types'

const noopUnsubscribe = () => undefined

export const noopNative: NativeBridge = {
  secretGet: () => Promise.resolve(null),
  secretSet: () => Promise.resolve(),
  secretDelete: () => Promise.resolve(),
  setTrayState: () => Promise.resolve(),
  idleConfig: () => Promise.resolve(),
  idleReset: () => Promise.resolve(),
  getShortcuts: () => Promise.resolve({ ...DEFAULT_SHORTCUTS }),
  setShortcuts: () => Promise.resolve(),
  toggleMini: () => Promise.resolve(),
  isAutostartEnabled: () => Promise.resolve(false),
  setAutostart: () => Promise.resolve(),
  checkForUpdate: () => Promise.resolve(null),
  downloadAndInstallUpdate: () => Promise.resolve('aborted'),
  relaunch: () => Promise.resolve(),
  getAppVersion: () => Promise.resolve(null),
  openExternalUrl: (url) => {
    window.open(url, '_blank', 'noopener,noreferrer')
    return Promise.resolve()
  },
  writeClipboardText: (text) => navigator.clipboard.writeText(text),
  requestNotificationPermission: () => Promise.resolve(false),
  sendNotification: () => Promise.resolve(),
  isWindowFocused: () => Promise.resolve(typeof document !== 'undefined' ? document.hasFocus() : true),
  setWindowFullscreen: () => Promise.resolve(),
  setWindowTheme: () => Promise.resolve(),
  getShortcutError: () => Promise.resolve(null),
  setLocale: () => Promise.resolve(),
  onTrayAction: () => noopUnsubscribe,
  onShortcut: () => noopUnsubscribe,
  onMenuAction: () => noopUnsubscribe,
  onShortcutError: () => noopUnsubscribe,
  onTimerEnded: () => noopUnsubscribe,
  onFlowNudge: () => noopUnsubscribe,
  onIdleReturned: () => noopUnsubscribe,
  onWindowFocus: () => noopUnsubscribe,
  onWindowFullscreenChange: () => noopUnsubscribe,
  onSystemWake: () => noopUnsubscribe,
}
