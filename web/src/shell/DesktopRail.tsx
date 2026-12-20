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
  Search,
  Settings,
  Sun,
  type LucideIcon,
} from 'lucide-react'
import { NavLink } from 'react-router'
import { useInboxTasksQuery } from '../api/queries'
import { useAuth } from '../auth/AuthProvider'
import { t } from '../i18n'
import { Kbd } from '../ui/Kbd'
import { paletteShortcutLabel } from './CommandPalette'
import { TimerPill } from './TimerPill'

interface RailItem {
  to: string
  label: string
  icon: LucideIcon
  end: boolean
  badge?: 'inbox'
}

const railGroups = (): { id: string; label: string; items: RailItem[] }[] => [
  {
    id: 'work',
    label: t('nav.groupWork'),
    items: [
      { to: '/', label: t('nav.today'), icon: Sun, end: true },
      { to: '/focus', label: t('nav.focus'), icon: Clock, end: false },
      { to: '/tasks', label: t('nav.tasks'), icon: CheckSquare, end: false },
      { to: '/inbox', label: t('nav.inbox'), icon: Inbox, end: false, badge: 'inbox' },
    ],
  },
  {
    id: 'review',
    label: t('nav.groupReview'),
    items: [
      { to: '/history', label: t('nav.history'), icon: History, end: false },
      { to: '/week', label: t('nav.week'), icon: CalendarDays, end: false },
      { to: '/insights', label: t('nav.insights'), icon: BarChart3, end: false },
    ],
  },
]

function initialOf(name: string | undefined): string {
  const trimmed = name?.trim()
  return trimmed ? trimmed.charAt(0).toLocaleUpperCase() : '?'
}

export interface DesktopRailProps {
  collapsed: boolean
  onToggle: () => void
  onQuickAdd: () => void
  onOpenPalette?: () => void
  /** Show the running timer above Quick add (pages without the "Now" panel). */
  showTimer?: boolean
}

/** The wide-screen navigation: grouped links, then Quick add and Settings pinned to the bottom. */
export function DesktopRail({ collapsed, onToggle, onQuickAdd, onOpenPalette, showTimer = false }: DesktopRailProps) {
  const { user } = useAuth()
  const inboxCount = useInboxTasksQuery().data?.length ?? 0

  const linkClass = ({ isActive }: { isActive: boolean }) =>
    [
      'flex min-h-10 items-center gap-3 rounded-[8px] py-2 text-[0.875rem] no-underline',
      collapsed ? 'justify-center px-0' : 'px-2.5',
      isActive ? 'bg-hema-soft font-semibold text-hema' : 'font-medium text-ink-soft hover:bg-surface hover:text-ink',
    ].join(' ')

  return (
    <nav
      aria-label={t('nav.main')}
      className={[
        'sticky top-0 flex h-dvh shrink-0 flex-col overflow-y-auto border-r border-line bg-surface-sunken py-4',
        collapsed ? 'w-16 px-2' : 'w-60 px-3',
      ].join(' ')}
    >
      <div className={`flex min-h-10 items-center ${collapsed ? 'justify-center' : 'justify-between pl-1.5'}`}>
        {!collapsed && (
          <p className="flex items-center gap-2.5 text-[1rem] font-bold tracking-[-0.01em] text-ink">
            <span aria-hidden="true" className="inline-flex size-7 items-center justify-center rounded-[8px] bg-hema text-hema-ink">
              <Clock className="size-4" strokeWidth={2.4} />
            </span>
            FocusFlow
          </p>
        )}
        <button
          type="button"
          onClick={onToggle}
          aria-label={collapsed ? t('shell.expandSidebar') : t('shell.collapseSidebar')}
          title={collapsed ? t('shell.expandSidebar') : t('shell.collapseSidebar')}
          aria-expanded={!collapsed}
          className="inline-flex min-h-9 min-w-9 items-center justify-center rounded-[8px] text-ink-soft hover:bg-surface hover:text-ink"
        >
          {collapsed ? <PanelLeftOpen className="size-4" aria-hidden="true" /> : <PanelLeftClose className="size-4" aria-hidden="true" />}
        </button>
      </div>

      {onOpenPalette && (
        <button
          type="button"
          onClick={onOpenPalette}
          aria-label={t('palette.open')}
          title={collapsed ? `${t('palette.open')} (${paletteShortcutLabel()})` : undefined}
          className={`mt-3 flex min-h-9 items-center gap-2.5 rounded-[8px] border border-line bg-surface text-[0.875rem] text-ink-faint hover:text-ink ${collapsed ? 'justify-center px-0' : 'px-2.5'}`}
        >
          <Search className="size-4 shrink-0" aria-hidden="true" />
          {!collapsed && (
            <>
              <span className="flex-1 text-left">{t('palette.search')}</span>
              <Kbd>{paletteShortcutLabel()}</Kbd>
            </>
          )}
        </button>
      )}

      <div className="mt-4 flex flex-col gap-3">
        {railGroups().map((group) => (
          <div key={group.id} role="group" aria-label={group.label} className="flex flex-col gap-0.5">
            {collapsed ? (
              <div aria-hidden="true" className="mx-2.5 my-1.5 h-px bg-line" />
            ) : (
              <p aria-hidden="true" className="px-2.5 pb-1 text-[0.6875rem] leading-4 font-bold tracking-[0.06em] text-ink-faint uppercase">
                {group.label}
              </p>
            )}
            {group.items.map(({ to, label, icon: Icon, end, badge }) => {
              const count = badge === 'inbox' ? inboxCount : 0
              const name = count > 0 ? t('nav.inboxWithCount', { count }) : label
              return (
                <NavLink
                  key={to}
                  to={to}
                  end={end}
                  className={linkClass}
                  aria-label={collapsed || count > 0 ? name : undefined}
                  title={collapsed ? name : undefined}
                >
                  <span className="relative inline-flex">
                    <Icon className="size-[18px] shrink-0" aria-hidden="true" />
                    {collapsed && count > 0 && (
                      <span aria-hidden="true" className="absolute -top-1 -right-1 size-2 rounded-full bg-hema" />
                    )}
                  </span>
                  {!collapsed && <span className="flex-1">{label}</span>}
                  {!collapsed && count > 0 && (
                    <span
                      aria-hidden="true"
                      data-testid="inbox-badge"
                      className="inline-flex h-5 min-w-5 items-center justify-center rounded-full bg-hema px-1.5 text-[0.71875rem] font-bold text-hema-ink"
                    >
                      {count > 99 ? '99+' : count}
                    </span>
                  )}
                </NavLink>
              )
            })}
          </div>
        ))}
      </div>

      <div className="flex-1" />

      {showTimer && <TimerPill collapsed={collapsed} />}

      <div className="flex flex-col gap-1.5 border-t border-line pt-3">
        <button
          type="button"
          onClick={onQuickAdd}
          aria-label={collapsed ? t('shell.quickAdd') : undefined}
          title={collapsed ? t('shell.quickAddShortcut') : undefined}
          className={`button card w-full ${collapsed ? 'justify-center px-0' : 'justify-start'}`}
        >
          <Plus className="size-[18px] shrink-0 text-hema" aria-hidden="true" />
          {!collapsed && (
            <>
              <span>{t('shell.quickAdd')}</span>
              <Kbd className="ml-auto">N</Kbd>
            </>
          )}
        </button>
        <NavLink
          to="/settings"
          aria-label={t('nav.settings')}
          title={collapsed ? t('nav.settings') : undefined}
          className={({ isActive }) =>
            [
              'flex min-h-11 items-center gap-2.5 rounded-[10px] no-underline',
              collapsed ? 'justify-center px-0' : 'px-2',
              isActive ? 'bg-hema-soft text-hema' : 'text-ink hover:bg-surface',
            ].join(' ')
          }
        >
          <span
            aria-hidden="true"
            className="inline-flex size-7 shrink-0 items-center justify-center rounded-full bg-hema-soft text-[0.8125rem] font-bold text-hema"
          >
            {initialOf(user?.displayName)}
          </span>
          {!collapsed && (
            <>
              <span className="flex min-w-0 flex-1 flex-col leading-tight">
                <span className="text-[0.875rem] font-semibold">{t('nav.settings')}</span>
                {user?.displayName && (
                  <span className="truncate text-[0.75rem] text-ink-faint">{user.displayName}</span>
                )}
              </span>
              <Settings className="size-[17px] shrink-0" aria-hidden="true" />
            </>
          )}
        </NavLink>
      </div>
    </nav>
  )
}
