export type Message = string | { one: string; other: string }

export interface AreaMessages<K extends string> {
  tr: Record<K, Message>
  en: Record<K, Message>
}

/**
 * One area's strings, Turkish (the source language) next to English. The English table must
 * name every Turkish key, so a missing translation fails the type check.
 */
export function defineMessages<const T extends Record<string, Message>>(
  tr: T,
  en: Record<keyof T & string, Message>,
): AreaMessages<keyof T & string> {
  return { tr, en }
}
