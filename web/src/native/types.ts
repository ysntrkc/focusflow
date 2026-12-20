import type { TimerMode, TimerPhase, TimerStatus } from '../api/timer'

export type TrayStatus = TimerStatus
export type TrayPhase = TimerPhase
export type TrayMode = TimerMode

export interface TrayStatePayload {
  status: TrayStatus
  phase: TrayPhase
  mode: TrayMode
  sessionId: string | null
  endsAtEpochMs: number | null
  segmentStartedAtEpochMs: number | null
  focusedBeforeMs: number | null
  pausedRemainingMs: number | null
  focusMinutes: number | null
  taskTitle: string | null
}

export type TrayAction = 'start-focus' | 'pause' | 'resume' | 'skip-break' | 'capture'
export type ShortcutAction = 'toggle' | 'capture'
export type MenuAction = 'settings'
export type MiniAction = 'start-focus' | 'pause' | 'resume'
/** A forced window theme, or null to follow the OS. */
export type WindowTheme = 'light' | 'dark' | null

export interface TimerEndedEvent {
  notified?: boolean
  sessionId?: string | null
  endsAtEpochMs?: number | null
}

export interface FlowNudgeEvent {
  notified?: boolean
  sessionId: string
  thresholdMinutes: number
}

export interface IdleReturnedEvent {
  sessionId: string
  fromEpochMs: number
  toEpochMs: number
}

export interface ShortcutPair {
  toggle: string
  capture: string
}

export const DEFAULT_SHORTCUTS: ShortcutPair = {
  toggle: 'CommandOrControl+Alt+Shift+F',
  capture: 'CommandOrControl+Alt+Shift+N',
}

export interface MiniStatePayload extends TrayStatePayload {
  display: string
  revision: number
}

export interface UpdateInfo {
  version: string
  body: string | null
  date: string | null
}

export type UpdateDownloadProgress =
  | { event: 'Started'; contentLength?: number }
  | { event: 'Progress'; chunkLength: number }
  | { event: 'Finished' }

export interface DownloadAndInstallOptions {
  onProgress?: (progress: UpdateDownloadProgress) => void
  canInstall?: () => boolean
}

export type UpdateInstallOutcome = 'installed' | 'aborted'

export interface NativeBridge {
  secretGet: () => Promise<string | null>
  secretSet: (token: string) => Promise<void>
  secretDelete: () => Promise<void>
  setTrayState: (state: TrayStatePayload) => Promise<void>
  idleConfig: (thresholdSeconds: number | null) => Promise<void>
  idleReset: () => Promise<void>
  getShortcuts: () => Promise<ShortcutPair>
  setShortcuts: (pair: ShortcutPair) => Promise<void>
  toggleMini: () => Promise<void>
  isAutostartEnabled: () => Promise<boolean>
  setAutostart: (enabled: boolean) => Promise<void>
  checkForUpdate: () => Promise<UpdateInfo | null>
  downloadAndInstallUpdate: (options?: DownloadAndInstallOptions) => Promise<UpdateInstallOutcome>
  relaunch: () => Promise<void>
  getAppVersion: () => Promise<string | null>
  openExternalUrl: (url: string) => Promise<void>
  writeClipboardText: (text: string) => Promise<void>
  requestNotificationPermission: () => Promise<boolean>
  sendNotification: (title: string, body: string) => Promise<void>
  isWindowFocused: () => Promise<boolean>
  setWindowFullscreen: (fullscreen: boolean) => Promise<void>
  setWindowTheme: (theme: WindowTheme) => Promise<void>
  getShortcutError: () => Promise<string | null>
  setLocale: (locale: string) => Promise<void>
  onTrayAction: (handler: (action: TrayAction) => void) => () => void
  onShortcut: (handler: (action: ShortcutAction) => void) => () => void
  onMenuAction: (handler: (action: MenuAction) => void) => () => void
  onShortcutError: (handler: (message: string) => void) => () => void
  onTimerEnded: (handler: (event: TimerEndedEvent) => void) => () => void
  onFlowNudge: (handler: (event: FlowNudgeEvent) => void) => () => void
  onIdleReturned: (handler: (event: IdleReturnedEvent) => void) => () => void
  onWindowFocus: (handler: () => void) => () => void
  onWindowFullscreenChange: (handler: (fullscreen: boolean) => void) => () => void
  onSystemWake: (handler: () => void) => () => void
}
