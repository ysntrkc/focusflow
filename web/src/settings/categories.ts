import {
  Bell,
  Clock,
  Globe,
  Laptop,
  Palette,
  ShieldCheck,
  Sparkles,
  Tag,
  UserRound,
  type LucideIcon,
} from 'lucide-react'
import { t } from '../i18n'

export type SettingsCategoryId =
  | 'focus'
  | 'appearance'
  | 'language'
  | 'sound'
  | 'tags'
  | 'desktop'
  | 'assistants'
  | 'account'
  | 'invites'

export interface SettingsCategory {
  id: SettingsCategoryId
  label: string
  icon: LucideIcon
  /** Kept on this device only, not synced. */
  deviceOnly?: boolean
  nativeOnly?: boolean
  adminOnly?: boolean
}

export interface SettingsGroup {
  id: string
  label: string
  categories: SettingsCategory[]
}

const settingsGroups = (): SettingsGroup[] => [
  {
    id: 'app',
    label: t('settings.group.app'),
    categories: [
      { id: 'focus', label: t('settings.cat.focus'), icon: Clock },
      { id: 'appearance', label: t('theme.title'), icon: Palette, deviceOnly: true },
      { id: 'language', label: t('settings.cat.language'), icon: Globe },
      { id: 'sound', label: t('settings.cat.sound'), icon: Bell, deviceOnly: true },
    ],
  },
  {
    id: 'workspace',
    label: t('settings.group.workspace'),
    categories: [{ id: 'tags', label: t('tags.title'), icon: Tag }],
  },
  {
    id: 'connections',
    label: t('settings.group.connections'),
    categories: [
      { id: 'desktop', label: t('desktop.title'), icon: Laptop, deviceOnly: true, nativeOnly: true },
      { id: 'assistants', label: t('settings.assistants'), icon: Sparkles },
    ],
  },
  {
    id: 'account',
    label: t('settings.group.account'),
    categories: [
      { id: 'account', label: t('settings.account'), icon: UserRound },
      { id: 'invites', label: t('settings.admin'), icon: ShieldCheck, adminOnly: true },
    ],
  },
]

export const DEFAULT_SETTINGS_CATEGORY: SettingsCategoryId = 'focus'
const LAST_CATEGORY_KEY = 'focusflow.settingsCategory'

export function visibleGroups(options: { native: boolean; admin: boolean }): SettingsGroup[] {
  return settingsGroups().map((group) => ({
    ...group,
    categories: group.categories.filter(
      (category) => (!category.nativeOnly || options.native) && (!category.adminOnly || options.admin),
    ),
  })).filter((group) => group.categories.length > 0)
}

export function rememberSettingsCategory(id: SettingsCategoryId): void {
  try {
    window.localStorage.setItem(LAST_CATEGORY_KEY, id)
  } catch {
    // Storage may be unavailable (private mode); the default category is fine then.
  }
}

export function lastSettingsCategory(allowed: SettingsCategoryId[]): SettingsCategoryId {
  try {
    const stored = window.localStorage.getItem(LAST_CATEGORY_KEY)
    if (stored && (allowed as string[]).includes(stored)) return stored as SettingsCategoryId
  } catch {
    // Fall through to the default.
  }
  return DEFAULT_SETTINGS_CATEGORY
}
