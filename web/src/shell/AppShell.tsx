import { useQueryClient } from '@tanstack/react-query'
import {
  BarChart3,
  CalendarDays,
  CheckSquare,
  Clock,
  History,
  Inbox,
  PanelLeftClose,
  PanelLeftOpen,
  Plus,
  Settings,
  Sun,
  X,
} from 'lucide-react'
import { useCallback, useEffect, useState } from 'react'
import { Link, NavLink, Outlet, useNavigate } from 'react-router'
import { defaultUserSettings } from '../api/phase1'
import { queryKeys, useSettingsQuery } from '../api/queries'
import { useAuth } from '../auth/AuthProvider'
import {
  cancelCaptureQueueFlushes,
  flushCaptureQueue,
  readCaptureQueue,
  subscribeCaptureQueue,
} from '../capture/captureQueue'
import { OFFLINE_CAPTURE_NOTICE, QuickCaptureDialog } from '../capture/QuickCaptureDialog'
import { IdleSheet } from '../desktop/IdleSheet'
import { syncIdleThresholdToNative } from '../desktop/idleSettings'
import { UpdateBanner } from '../desktop/UpdateBanner'
import { TimerBoundDesktopUpdaterProvider } from '../desktop/useUpdater'
import { dateKeyInTimeZone, formatTimeInTimeZone } from '../lib/date'
import {
  isNativeApp,
  onMenuAction,
  onShortcut,
  onSystemWake,
  onTrayAction,
  onWindowFocus,
  setNativeLocale,
} from '../native'
import { initShortcutErrorMonitor } from '../native/shortcutError'
import {
  extractFailedSessionRanges,
  OFFLINE_SYNC_FAILED_TITLE,
} from '../timer/offline'
import { TimerProvider, useTimer } from '../timer/TimerProvider'
import { TimerSlot } from '../timer/TimerSlot'
import { NoticeProvider, useNotice } from './NoticeContext'
import { isMacPlatform, isSettingsShortcut } from './settingsShortcut'
import { useIsDesktop } from './useIsDesktop'
import { useSidebarCollapsed } from './useSidebarCollapsed'
import { getLocale, t } from '../i18n'

const desktopNavItems = [
  { to: '/', label: t('nav.today'), icon: Sun, end: true },
  { to: '/focus', label: t('nav.focus'), icon: Clock, end: false },
  { to: '/tasks', label: t('nav.tasks'), icon: CheckSquare, end: false },
  { to: '/inbox', label: t('nav.inbox'), icon: Inbox, end: false },
  { to: '/history', label: t('nav.history'), icon: History, end: false },
  { to: '/week', label: t('nav.week'), icon: CalendarDays, end: false },
  { to: '/insights', label: t('nav.insights'), icon: BarChart3, end: false },
  { to: '/settings', label: t('nav.settings'), icon: Settings, end: false },
] as const

function isTypingTarget(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false
  if (
    target instanceof HTMLInputElement
    || target instanceof HTMLTextAreaElement
    || target instanceof HTMLSelectElement
  ) {
    return true
  }
  if (target.isContentEditable) return true
  return target.closest('[contenteditable="true"]') !== null
}

function ShellLayout() {
  const isDesktop = useIsDesktop()
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const { user } = useAuth()
  const userId = user?.id ?? null
  const { notice, clearNotice } = useNotice()
  const { failedSyncs, dismissFailedSync } = useTimer()
  const settingsQuery = useSettingsQuery()
  const timeZone = settingsQuery.data?.timeZone ?? defaultUserSettings.timeZone
  const [captureOpen, setCaptureOpen] = useState(false)
  const [sidebarCollapsed, toggleSidebar] = useSidebarCollapsed()
  const [queuedCount, setQueuedCount] = useState(() => (userId ? readCaptureQueue(userId).length : 0))

  const closeCapture = useCallback(() => setCaptureOpen(false), [])

  useEffect(() => {
    if (!userId) {
      setQueuedCount(0)
      return
    }

    let active = true
    setQueuedCount(readCaptureQueue(userId).length)

    const unsubscribe = subscribeCaptureQueue(() => {
      if (active) setQueuedCount(readCaptureQueue(userId).length)
    })

    function flush() {
      if (!active || !userId) return
      void flushCaptureQueue(userId)
        .then(({ flushed, remaining }) => {
          if (!active) return
          if (flushed > 0) {
            void queryClient.invalidateQueries({ queryKey: queryKeys.allTasks })
            if (remaining === 0) {
              clearNotice()
            }
          }
        })
        .catch(() => undefined)
    }

    flush()
    window.addEventListener('online', flush)
    const unsubscribeFocus = onWindowFocus(flush)
    const unsubscribeWake = onSystemWake(flush)
    return () => {
      active = false
      unsubscribe()
      window.removeEventListener('online', flush)
      unsubscribeFocus()
      unsubscribeWake()
      cancelCaptureQueueFlushes()
    }
  }, [userId, queryClient, clearNotice])

  useEffect(() => {
    if (!isNativeApp()) return
    initShortcutErrorMonitor()
    void setNativeLocale(getLocale()).catch(() => undefined)
    void syncIdleThresholdToNative().catch(() => undefined)

    const unsubscribeTray = onTrayAction((action) => {
      if (action === 'capture') {
        setCaptureOpen(true)
      }
    })
    const unsubscribeShortcut = onShortcut((action) => {
      if (action === 'capture') {
        setCaptureOpen(true)
      }
    })

    return () => {
      unsubscribeTray()
      unsubscribeShortcut()
    }
  }, [])

  useEffect(() => {
    if (!isNativeApp()) return
    return onMenuAction((action) => {
      if (action !== 'settings') return
      if (document.querySelector('dialog[open], [role="dialog"]')) return
      void navigate('/settings')
    })
  }, [navigate])

  useEffect(() => {
    const mac = isMacPlatform()
    function handleKeyDown(event: KeyboardEvent) {
      if (!isSettingsShortcut(event, mac)) return
      if (document.querySelector('dialog[open], [role="dialog"]')) return

      event.preventDefault()
      void navigate('/settings')
    }

    window.addEventListener('keydown', handleKeyDown)
    return () => window.removeEventListener('keydown', handleKeyDown)
  }, [navigate])

  useEffect(() => {
    function handleKeyDown(event: KeyboardEvent) {
      if (captureOpen) return
      if (event.metaKey || event.ctrlKey || event.altKey || event.shiftKey) return
      if (event.key !== 'n') return
      if (isTypingTarget(event.target)) return
      if (document.querySelector('dialog[open], [role="dialog"]')) return

      event.preventDefault()
      setCaptureOpen(true)
    }

    window.addEventListener('keydown', handleKeyDown)
    return () => window.removeEventListener('keydown', handleKeyDown)
  }, [captureOpen])

  const railLinkClass = ({ isActive }: { isActive: boolean }) =>
    [
      'flex min-h-11 items-center gap-3 rounded-[8px] py-2 text-[0.875rem] font-semibold no-underline lg:min-h-10',
      sidebarCollapsed ? 'justify-center px-0' : 'px-3',
      isActive
        ? 'bg-hema/10 text-hema'
        : 'text-ink-soft hover:bg-surface hover:text-ink',
    ].join(' ')

  const bottomLinkClass = ({ isActive }: { isActive: boolean }) =>
    [
      'flex min-h-11 flex-1 flex-col items-center justify-center gap-0.5 px-1 py-1.5 text-[0.75rem] font-semibold no-underline',
      isActive ? 'text-hema' : 'text-ink-soft',
    ].join(' ')

  const bannerContent = (
    <>
      {isNativeApp() && <UpdateBanner />}
      {notice && (
        <div
          role="status"
          aria-live="polite"
          className="mb-6 flex items-center justify-between gap-3 rounded-[8px] border border-line bg-surface px-4 py-2.5 text-[0.875rem] text-ink"
        >
          <span>{notice}</span>
          <button
            type="button"
            onClick={clearNotice}
            aria-label={t('shell.dismissNotice')}
            className="inline-flex min-h-9 min-w-9 items-center justify-center rounded-[8px] text-ink-soft hover:text-ink"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>
      )}
      {queuedCount > 0 && notice !== OFFLINE_CAPTURE_NOTICE && (
        <div
          role="status"
          aria-live="polite"
          className="mb-6 rounded-[8px] border border-line bg-surface px-4 py-2.5 text-[0.875rem] text-ink-soft"
        >
          {OFFLINE_CAPTURE_NOTICE} ({queuedCount})
        </div>
      )}
      {failedSyncs.map((entry) => {
        const ranges = extractFailedSessionRanges(entry.payload)
        return (
          <div
            key={entry.syncId}
            role="alert"
            className="mb-6 space-y-2 rounded-[8px] border border-danger/40 bg-surface px-4 py-3 text-[0.875rem] text-ink"
          >
            <div className="flex items-start justify-between gap-3">
              <p className="font-semibold text-danger">{OFFLINE_SYNC_FAILED_TITLE}</p>
              <button
                type="button"
                onClick={() => dismissFailedSync(entry.syncId)}
                aria-label={t('shell.dismissWarning')}
                className="inline-flex min-h-9 min-w-9 shrink-0 items-center justify-center rounded-[8px] text-ink-soft hover:text-ink"
              >
                <X className="h-4 w-4" aria-hidden="true" />
              </button>
            </div>
            {ranges.length > 0 && (
              <ul className="space-y-1 text-ink-soft">
                {ranges.map((range) => (
                  <li key={range.id} className="duration-num">
                    {dateKeyInTimeZone(range.startedAt, timeZone)}{' '}
                    {formatTimeInTimeZone(range.startedAt, timeZone)}–{formatTimeInTimeZone(range.endedAt, timeZone)}
                  </li>
                ))}
              </ul>
            )}
            <p>
              <Link
                to="/history?add=1"
                className="font-semibold text-hema underline"
              >
                {t('shell.addInHistory')}
              </Link>
            </p>
          </div>
        )
      })}
    </>
  )

  if (isDesktop) {
    return (
      <div className="flex min-h-dvh bg-ground text-ink">
        <nav
          aria-label={t('nav.main')}
          className={[
            'sticky top-0 flex h-dvh shrink-0 flex-col justify-between overflow-y-auto border-r border-line bg-ground py-6',
            sidebarCollapsed ? 'w-16 px-2' : 'w-52 px-3',
          ].join(' ')}
        >
          <div className="space-y-6">
            <div
              className={`flex min-h-9 items-center ${sidebarCollapsed ? 'justify-center' : 'justify-between pl-3'}`}
            >
              {!sidebarCollapsed && (
                <p className="text-[1rem] font-semibold text-ink">FocusFlow</p>
              )}
              <button
                type="button"
                onClick={toggleSidebar}
                aria-label={sidebarCollapsed ? t('shell.expandSidebar') : t('shell.collapseSidebar')}
                title={sidebarCollapsed ? t('shell.expandSidebar') : t('shell.collapseSidebar')}
                aria-expanded={!sidebarCollapsed}
                className="inline-flex min-h-9 min-w-9 items-center justify-center rounded-[8px] text-ink-soft hover:bg-surface hover:text-ink"
              >
                {sidebarCollapsed ? (
                  <PanelLeftOpen className="h-4 w-4" aria-hidden="true" />
                ) : (
                  <PanelLeftClose className="h-4 w-4" aria-hidden="true" />
                )}
              </button>
            </div>
            <div className="space-y-1">
              {desktopNavItems.map(({ to, label, icon: Icon, end }) => (
                <NavLink
                  key={to}
                  to={to}
                  end={end}
                  className={railLinkClass}
                  aria-label={sidebarCollapsed ? label : undefined}
                  title={sidebarCollapsed ? label : undefined}
                >
                  <Icon className="h-4 w-4 shrink-0" aria-hidden="true" />
                  {!sidebarCollapsed && <span>{label}</span>}
                </NavLink>
              ))}
            </div>
          </div>
          <div className={sidebarCollapsed ? '' : 'px-3'}>
            <button
              type="button"
              onClick={() => setCaptureOpen(true)}
              aria-label={sidebarCollapsed ? t('shell.quickAdd') : undefined}
              title={sidebarCollapsed ? t('shell.quickAddShortcut') : undefined}
              className={`button w-full text-ink-soft ${sidebarCollapsed ? 'justify-center px-0' : 'justify-start'}`}
            >
              <Plus className="h-4 w-4 shrink-0" aria-hidden="true" />
              {!sidebarCollapsed && (
                <>
                  <span>{t('shell.quickAdd')}</span>
                  <kbd className="ml-auto rounded border border-line px-1.5 py-0.5 text-[0.75rem] text-ink-soft">
                    n
                  </kbd>
                </>
              )}
            </button>
          </div>
        </nav>

        <main className="min-w-0 flex-1 px-8 py-10">
          <div className="max-w-[44rem]">
            {bannerContent}
            <Outlet />
          </div>
        </main>

        <TimerSlot variant="panel" />
        <QuickCaptureDialog open={captureOpen} onClose={closeCapture} />
        {isNativeApp() && <IdleSheet />}
      </div>
    )
  }

  return (
    <div className="flex min-h-dvh flex-col bg-ground text-ink">
      <TimerSlot variant="strip" />

      <header className="flex items-center justify-between border-b border-line px-4 py-2.5">
        <span className="text-[1rem] font-semibold text-ink">FocusFlow</span>
        <div className="flex items-center gap-1">
          <NavLink
            to="/insights"
            aria-label={t('nav.insights')}
            className={({ isActive }) =>
              `inline-flex min-h-11 min-w-11 items-center justify-center rounded-[8px] no-underline ${isActive ? 'text-hema' : 'text-ink-soft'}`
            }
          >
            <BarChart3 className="h-5 w-5" aria-hidden="true" />
          </NavLink>
          <NavLink
            to="/inbox"
            aria-label={t('nav.inbox')}
            className={({ isActive }) =>
              `inline-flex min-h-11 min-w-11 items-center justify-center rounded-[8px] no-underline ${isActive ? 'text-hema' : 'text-ink-soft'}`
            }
          >
            <Inbox className="h-5 w-5" aria-hidden="true" />
          </NavLink>
          <NavLink
            to="/settings"
            aria-label={t('nav.settings')}
            className={({ isActive }) =>
              `inline-flex min-h-11 min-w-11 items-center justify-center rounded-[8px] no-underline ${isActive ? 'text-hema' : 'text-ink-soft'}`
            }
          >
            <Settings className="h-5 w-5" aria-hidden="true" />
          </NavLink>
        </div>
      </header>

      <main className="flex-1 px-4 pb-24 pt-6">
        <div className="max-w-[44rem]">
          {bannerContent}
          <Outlet />
        </div>
      </main>

      <nav
        aria-label={t('nav.bottom')}
        className="fixed inset-x-0 bottom-0 z-30 flex items-center border-t border-line bg-surface px-1 pb-[env(safe-area-inset-bottom)]"
      >
        <NavLink to="/" end className={bottomLinkClass}>
          <Sun className="h-5 w-5" aria-hidden="true" />
          <span>{t('nav.today')}</span>
        </NavLink>
        <NavLink to="/focus" className={bottomLinkClass}>
          <Clock className="h-5 w-5" aria-hidden="true" />
          <span>{t('nav.focus')}</span>
        </NavLink>
        <button
          type="button"
          aria-label={t('shell.addToInbox')}
          onClick={() => setCaptureOpen(true)}
          className="mx-1 inline-flex min-h-11 min-w-11 items-center justify-center rounded-[8px] bg-hema text-hema-ink"
        >
          <Plus className="h-5 w-5" aria-hidden="true" />
        </button>
        <NavLink to="/tasks" className={bottomLinkClass}>
          <CheckSquare className="h-5 w-5" aria-hidden="true" />
          <span>{t('nav.tasks')}</span>
        </NavLink>
        <NavLink to="/history" className={bottomLinkClass}>
          <History className="h-5 w-5" aria-hidden="true" />
          <span>{t('nav.history')}</span>
        </NavLink>
      </nav>

      <QuickCaptureDialog open={captureOpen} onClose={closeCapture} />
      {isNativeApp() && <IdleSheet />}
    </div>
  )
}

export function AppShell() {
  return (
    <NoticeProvider>
      <TimerProvider>
        {isNativeApp() ? (
          <TimerBoundDesktopUpdaterProvider>
            <ShellLayout />
          </TimerBoundDesktopUpdaterProvider>
        ) : (
          <ShellLayout />
        )}
      </TimerProvider>
    </NoticeProvider>
  )
}
