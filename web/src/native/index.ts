import { noopNative } from './noop'
import {
  DEFAULT_SHORTCUTS,
  type DownloadAndInstallOptions,
  type FlowNudgeEvent,
  type IdleReturnedEvent,
  type MenuAction,
  type NativeBridge,
  type ShortcutAction,
  type ShortcutPair,
  type TimerEndedEvent,
  type TrayAction,
  type TrayStatePayload,
  type UpdateInfo,
  type UpdateInstallOutcome,
  type WindowTheme,
} from './types'

export { DEFAULT_SHORTCUTS }
export type {
  DownloadAndInstallOptions,
  FlowNudgeEvent,
  IdleReturnedEvent,
  MenuAction,
  MiniAction,
  MiniStatePayload,
  NativeBridge,
  ShortcutAction,
  ShortcutPair,
  TimerEndedEvent,
  TrayAction,
  TrayMode,
  TrayPhase,
  TrayStatePayload,
  TrayStatus,
  UpdateDownloadProgress,
  UpdateInfo,
  UpdateInstallOutcome,
  WindowTheme,
} from './types'

export function isNativeApp(): boolean {
  return import.meta.env.VITE_NATIVE === 'tauri'
}

export function getApiOrigin(): string {
  if (isNativeApp()) {
    const configured = import.meta.env.VITE_API_ORIGIN?.trim()
    if (configured) {
      return configured.replace(/\/+$/, '')
    }
  }
  return window.location.origin
}

let cachedBridgePromise: Promise<NativeBridge> | null = null

function getBridge(): Promise<NativeBridge> {
  if (import.meta.env.VITE_NATIVE !== 'tauri') {
    return Promise.resolve(noopNative)
  }
  cachedBridgePromise ??= import('./tauri').then((mod) => mod.tauriNative)
  return cachedBridgePromise
}

export function resetNativeBridgeCache(): void {
  cachedBridgePromise = null
}

function subscribeAsync<TArgs extends unknown[]>(
  subscribe: (bridge: NativeBridge, ...args: TArgs) => () => void,
  ...args: TArgs
): () => void {
  if (!isNativeApp()) return () => undefined

  let active = true
  let cleanup: (() => void) | null = null

  void getBridge()
    .then((bridge) => {
      if (!active) return
      cleanup = subscribe(bridge, ...args)
    })
    .catch(() => undefined)

  return () => {
    active = false
    if (cleanup) {
      cleanup()
      cleanup = null
    }
  }
}

export async function secretGet(): Promise<string | null> {
  return (await getBridge()).secretGet()
}

export async function secretSet(token: string): Promise<void> {
  return (await getBridge()).secretSet(token)
}

export async function secretDelete(): Promise<void> {
  return (await getBridge()).secretDelete()
}

export async function setTrayState(state: TrayStatePayload): Promise<void> {
  if (!isNativeApp()) return
  return (await getBridge()).setTrayState(state)
}

export async function idleConfig(thresholdSeconds: number | null): Promise<void> {
  if (!isNativeApp()) return
  return (await getBridge()).idleConfig(thresholdSeconds)
}

export async function idleReset(): Promise<void> {
  if (!isNativeApp()) return
  return (await getBridge()).idleReset()
}

export async function getShortcuts(): Promise<ShortcutPair> {
  if (!isNativeApp()) return { ...DEFAULT_SHORTCUTS }
  return (await getBridge()).getShortcuts()
}

export async function setShortcuts(pair: ShortcutPair): Promise<void> {
  if (!isNativeApp()) return
  return (await getBridge()).setShortcuts(pair)
}

export async function toggleMini(): Promise<void> {
  if (!isNativeApp()) return
  return (await getBridge()).toggleMini()
}

export async function isAutostartEnabled(): Promise<boolean> {
  if (!isNativeApp()) return false
  return (await getBridge()).isAutostartEnabled()
}

export async function setAutostart(enabled: boolean): Promise<void> {
  if (!isNativeApp()) return
  return (await getBridge()).setAutostart(enabled)
}

export async function checkForUpdate(): Promise<UpdateInfo | null> {
  if (!isNativeApp()) return null
  return (await getBridge()).checkForUpdate()
}

export async function downloadAndInstallUpdate(
  options?: DownloadAndInstallOptions,
): Promise<UpdateInstallOutcome> {
  if (!isNativeApp()) return 'aborted'
  return (await getBridge()).downloadAndInstallUpdate(options)
}

export async function relaunch(): Promise<void> {
  if (!isNativeApp()) return
  return (await getBridge()).relaunch()
}

export async function getAppVersion(): Promise<string | null> {
  if (!isNativeApp()) return null
  return (await getBridge()).getAppVersion()
}

export async function openExternalUrl(url: string): Promise<void> {
  return (await getBridge()).openExternalUrl(url)
}

export async function writeClipboardText(text: string): Promise<void> {
  return (await getBridge()).writeClipboardText(text)
}

export async function requestNativeNotificationPermission(): Promise<boolean> {
  return (await getBridge()).requestNotificationPermission()
}

export async function sendNativeNotification(title: string, body: string): Promise<void> {
  return (await getBridge()).sendNotification(title, body)
}

export async function isWindowFocused(): Promise<boolean> {
  return (await getBridge()).isWindowFocused()
}

export async function setWindowFullscreen(fullscreen: boolean): Promise<void> {
  if (!isNativeApp()) return
  return (await getBridge()).setWindowFullscreen(fullscreen)
}

export async function setWindowTheme(theme: WindowTheme): Promise<void> {
  if (!isNativeApp()) return
  return (await getBridge()).setWindowTheme(theme)
}

export async function getShortcutError(): Promise<string | null> {
  if (!isNativeApp()) return null
  return (await getBridge()).getShortcutError()
}

/** Tells the desktop shell which language to use for the tray, app menu and notifications. */
export async function setNativeLocale(locale: string): Promise<void> {
  if (!isNativeApp()) return
  return (await getBridge()).setLocale(locale)
}

export function onTrayAction(handler: (action: TrayAction) => void): () => void {
  return subscribeAsync((bridge, cb) => bridge.onTrayAction(cb), handler)
}

export function onShortcut(handler: (action: ShortcutAction) => void): () => void {
  return subscribeAsync((bridge, cb) => bridge.onShortcut(cb), handler)
}

export function onMenuAction(handler: (action: MenuAction) => void): () => void {
  return subscribeAsync((bridge, cb) => bridge.onMenuAction(cb), handler)
}

export function onShortcutError(handler: (message: string) => void): () => void {
  return subscribeAsync((bridge, cb) => bridge.onShortcutError(cb), handler)
}

export function onTimerEnded(handler: (event: TimerEndedEvent) => void): () => void {
  return subscribeAsync((bridge, cb) => bridge.onTimerEnded(cb), handler)
}

export function onFlowNudge(handler: (event: FlowNudgeEvent) => void): () => void {
  return subscribeAsync((bridge, cb) => bridge.onFlowNudge(cb), handler)
}

export function onIdleReturned(handler: (event: IdleReturnedEvent) => void): () => void {
  return subscribeAsync((bridge, cb) => bridge.onIdleReturned(cb), handler)
}

export function onWindowFocus(handler: () => void): () => void {
  return subscribeAsync((bridge, cb) => bridge.onWindowFocus(cb), handler)
}

export function onSystemWake(handler: () => void): () => void {
  return subscribeAsync((bridge, cb) => bridge.onSystemWake(cb), handler)
}

export function onWindowFullscreenChange(handler: (fullscreen: boolean) => void): () => void {
  return subscribeAsync((bridge, cb) => bridge.onWindowFullscreenChange(cb), handler)
}
