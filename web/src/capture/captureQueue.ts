import { ApiError, isNetworkFailure } from '../api/client'
import { createTask } from '../api/phase1'
import { t } from '../i18n'

export { isNetworkFailure }

const CAPTURE_QUEUE_KEY_PREFIX = 'focusflow.captureQueue'

export const CAPTURE_STORAGE_ERROR_MESSAGE =
  t('capture.storageFailed')

export class CaptureStorageError extends Error {
  constructor(message: string = CAPTURE_STORAGE_ERROR_MESSAGE, options?: ErrorOptions) {
    super(message, options)
    this.name = 'CaptureStorageError'
  }
}

export interface QueuedCapture {
  id: string
  title: string
  createdAt: string
  projectId?: string
  tagIds?: string[]
  /** The line as typed, when `#tag` or `@project` markers were taken out of the title. */
  text?: string
}

/** The server's limit on a task title. */
const MAX_TITLE_LENGTH = 200

/**
 * Creates the queued task. Its project or tags may have been deleted since the capture; then the
 * task goes in with the line as typed, so the markers stay readable and the queue moves on.
 */
async function sendCapture(item: QueuedCapture, signal: AbortSignal): Promise<void> {
  const { id, title, projectId, tagIds, text } = item
  try {
    await createTask({ id, title, status: 'INBOX', projectId, tagIds }, signal)
  } catch (error) {
    const labelled = projectId !== undefined || tagIds !== undefined
    if (!labelled || !isRejectedLabel(error)) throw error
    const plainTitle = text && text.length <= MAX_TITLE_LENGTH ? text : title
    await createTask({ id, title: plainTitle, status: 'INBOX' }, signal)
  }
}

/** The server refused the request because of an unknown or deleted project or tag. */
export function isRejectedLabel(error: unknown): boolean {
  return error instanceof ApiError && (error.status === 404 || error.status === 422)
}

interface InFlightFlush {
  controller: AbortController
  promise: Promise<{ flushed: number; remaining: number }>
}

const listeners = new Set<() => void>()
const inFlightByUser = new Map<string, InFlightFlush>()
let sessionEpoch = 0

export function captureQueueKey(userId: string): string {
  return `${CAPTURE_QUEUE_KEY_PREFIX}:${userId}`
}

function notify() {
  for (const listener of listeners) listener()
}

export function subscribeCaptureQueue(listener: () => void) {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

function parseQueuedCaptures(raw: string | null): QueuedCapture[] {
  if (!raw) return []
  try {
    const parsed: unknown = JSON.parse(raw)
    if (!Array.isArray(parsed)) return []
    return parsed.filter((item): item is QueuedCapture => (
      typeof item === 'object'
      && item !== null
      && typeof (item as Record<string, unknown>).id === 'string'
      && typeof (item as Record<string, unknown>).title === 'string'
      && typeof (item as Record<string, unknown>).createdAt === 'string'
    ))
  } catch {
    return []
  }
}

function readCaptureQueueStrict(userId: string): QueuedCapture[] {
  let raw: string | null
  try {
    raw = window.localStorage.getItem(captureQueueKey(userId))
  } catch (error) {
    throw new CaptureStorageError(CAPTURE_STORAGE_ERROR_MESSAGE, { cause: error })
  }
  return parseQueuedCaptures(raw)
}

export function readCaptureQueue(userId: string): QueuedCapture[] {
  if (!userId) return []
  try {
    return readCaptureQueueStrict(userId)
  } catch {
    return []
  }
}

function writeCaptureQueue(userId: string, items: QueuedCapture[]) {
  const key = captureQueueKey(userId)
  try {
    if (items.length === 0) {
      window.localStorage.removeItem(key)
    } else {
      window.localStorage.setItem(key, JSON.stringify(items))
    }
  } catch (error) {
    throw new CaptureStorageError(CAPTURE_STORAGE_ERROR_MESSAGE, { cause: error })
  }
  notify()
}

export function enqueueCapture(userId: string, item: QueuedCapture): QueuedCapture[] {
  const existing = readCaptureQueueStrict(userId)
  if (existing.some((entry) => entry.id === item.id)) return existing
  const next = [...existing, item]
  writeCaptureQueue(userId, next)
  return next
}

function removeAcknowledgedCapture(userId: string, id: string): QueuedCapture[] {
  const latest = readCaptureQueue(userId)
  const remaining = latest.filter((entry) => entry.id !== id)
  if (remaining.length !== latest.length) {
    writeCaptureQueue(userId, remaining)
  }
  return remaining
}

export function cancelCaptureQueueFlushes() {
  sessionEpoch += 1
  for (const entry of inFlightByUser.values()) {
    entry.controller.abort()
  }
  inFlightByUser.clear()
}

export function flushCaptureQueue(userId: string): Promise<{ flushed: number; remaining: number }> {
  if (!userId) {
    return Promise.resolve({ flushed: 0, remaining: 0 })
  }

  const existing = inFlightByUser.get(userId)
  if (existing) return existing.promise

  const snapshot = readCaptureQueue(userId)
  if (snapshot.length === 0) {
    return Promise.resolve({ flushed: 0, remaining: 0 })
  }

  const myEpoch = sessionEpoch
  const controller = new AbortController()

  const promise = (async () => {
    let flushed = 0

    for (const item of snapshot) {
      if (myEpoch !== sessionEpoch || controller.signal.aborted) {
        break
      }

      try {
        await sendCapture(item, controller.signal)
        flushed += 1
        try {
          removeAcknowledgedCapture(userId, item.id)
        } catch {
          // Task is already acknowledged on the server; 409 deduplicates if retried later.
        }
      } catch (error) {
        if (myEpoch !== sessionEpoch || controller.signal.aborted) {
          break
        }
        if (error instanceof ApiError && error.status === 409) {
          // Already created on the server with the same client UUIDv7 id.
          flushed += 1
          try {
            removeAcknowledgedCapture(userId, item.id)
          } catch {
            // Ignore storage cleanup error after server acknowledgement.
          }
          continue
        }
        // Keep this item and everything after it for a later retry.
        break
      }
    }

    return { flushed, remaining: readCaptureQueue(userId).length }
  })().finally(() => {
    const current = inFlightByUser.get(userId)
    if (current?.promise === promise) {
      inFlightByUser.delete(userId)
    }
  })

  inFlightByUser.set(userId, { controller, promise })
  return promise
}
