import { account } from './areas/account'
import { assistants } from './areas/assistants'
import { common } from './areas/common'
import { history } from './areas/history'
import { review } from './areas/review'
import { settings } from './areas/settings'
import { shell } from './areas/shell'
import { tasks } from './areas/tasks'
import { timer } from './areas/timer'
import { today } from './areas/today'
import type { Message } from './define'

export const areas = [common, shell, settings, tasks, timer, today, history, review, assistants, account] as const

type AreaKeys<A> = A extends { tr: Record<infer K, unknown> } ? K : never
export type MessageKey = AreaKeys<(typeof areas)[number]>

export const catalog = {
  tr: Object.assign({}, ...areas.map((area) => area.tr)) as Record<MessageKey, Message>,
  en: Object.assign({}, ...areas.map((area) => area.en)) as Record<MessageKey, Message>,
}
