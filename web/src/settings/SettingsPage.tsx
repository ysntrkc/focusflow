import { ChevronLeft, ChevronRight } from 'lucide-react'
import { useEffect } from 'react'
import { Link, Navigate, NavLink, Outlet, useLocation } from 'react-router'
import { useAuth } from '../auth/AuthProvider'
import { t } from '../i18n'
import { isNativeApp } from '../native'
import { useIsDesktop } from '../shell/useIsDesktop'
import {
  lastSettingsCategory,
  rememberSettingsCategory,
  visibleGroups,
  type SettingsCategoryId,
  type SettingsGroup,
} from './categories'

function useSettingsGroups(): SettingsGroup[] {
  const { user } = useAuth()
  return visibleGroups({ native: isNativeApp(), admin: user?.role === 'ADMIN' })
}

function activeCategory(pathname: string): SettingsCategoryId | null {
  const segment = pathname.replace(/^\/settings\/?/, '').split('/')[0]
  return segment ? (segment as SettingsCategoryId) : null
}

function CategoryNav({ groups }: { groups: SettingsGroup[] }) {
  return (
    <nav aria-label={t('settings.categories')} className="flex flex-col gap-3.5">
      {groups.map((group) => (
        <div key={group.id} className="flex flex-col gap-0.5">
          <p aria-hidden="true" className="px-2.5 pb-1 text-[0.6875rem] leading-4 font-bold tracking-[0.06em] text-ink-faint uppercase">
            {group.label}
          </p>
          {group.categories.map(({ id, label, icon: Icon, deviceOnly }) => (
            <NavLink
              key={id}
              to={`/settings/${id}`}
              className={({ isActive }) =>
                `flex min-h-11 items-center gap-2.5 rounded-[8px] px-2.5 text-[0.875rem] no-underline lg:min-h-9 ${
                  isActive ? 'bg-hema-soft font-semibold text-hema' : 'font-medium text-ink hover:bg-surface'
                }`
              }
            >
              <Icon className="size-[17px] shrink-0" aria-hidden="true" />
              <span className="flex-1">{label}</span>
              {deviceOnly && <span className="text-[0.6875rem] text-ink-faint">{t('settings.thisDevice')}</span>}
              <ChevronRight className="size-4 text-ink-faint lg:hidden" aria-hidden="true" />
            </NavLink>
          ))}
        </div>
      ))}
    </nav>
  )
}

/** Settings: a category menu on the left and the chosen category on the right; a list then a page on phones. */
export function SettingsPage() {
  const isDesktop = useIsDesktop()
  const groups = useSettingsGroups()
  const { pathname } = useLocation()
  const category = activeCategory(pathname)
  const allowed = groups.flatMap((group) => group.categories.map((c) => c.id))

  useEffect(() => {
    if (category && (allowed as string[]).includes(category)) rememberSettingsCategory(category)
  }, [category, allowed])

  if (!category && isDesktop) {
    return <Navigate to={`/settings/${lastSettingsCategory(allowed)}`} replace />
  }

  return (
    <div className="space-y-6">
      {category && !isDesktop ? (
        <Link to="/settings" className="inline-flex min-h-11 items-center gap-1 text-[0.875rem] font-semibold no-underline">
          <ChevronLeft className="size-4" aria-hidden="true" />
          {t('settings.title')}
        </Link>
      ) : (
        <h1 className="text-[1.625rem] leading-8 font-bold tracking-[-0.01em]">{t('settings.title')}</h1>
      )}
      <div className="flex flex-wrap items-start gap-10">
        {(isDesktop || !category) && (
          <div className="w-full lg:sticky lg:top-6 lg:w-[220px] lg:shrink-0">
            <CategoryNav groups={groups} />
          </div>
        )}
        {category && (
          <div className="min-w-0 flex-[1_1_480px] lg:max-w-[45rem]">
            <Outlet />
          </div>
        )}
      </div>
    </div>
  )
}
