import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import type { CreateTaskRequest, Tag } from '../api/phase1'
import type { TokenPairResponse, UserResponse } from '../api/schema'
import { todayInTimeZone } from '../lib/date'
import { apiUrl, defaultSettings, defaultTimerHandlers, makeProject, makeTask, tokens, user } from '../test/fixtures'
import { renderApp } from '../test/renderApp'
import {
  CAPTURE_STORAGE_ERROR_MESSAGE,
  captureQueueKey,
  enqueueCapture,
  flushCaptureQueue,
  readCaptureQueue,
} from './captureQueue'

const today = todayInTimeZone(defaultSettings.timeZone)

const aliceUser: UserResponse = {
  id: 'user-alice',
  email: 'alice@example.com',
  displayName: 'Alice',
  role: 'USER',
}
const bobUser: UserResponse = {
  id: 'user-bob',
  email: 'bob@example.com',
  displayName: 'Bob',
  role: 'USER',
}

const aliceTokens: TokenPairResponse = {
  accessToken: 'alice-token',
  expiresIn: 900,
  user: aliceUser,
}
const bobTokens: TokenPairResponse = {
  accessToken: 'bob-token',
  expiresIn: 900,
  user: bobUser,
}

const tagList: Tag[] = [
  { id: 'tag-code', name: 'Kod', color: '#3D3A8C', version: 0 },
  { id: 'tag-writing', name: 'Yazım', color: '#C2486F', version: 0 },
]

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl('/projects'), () => HttpResponse.json([])),
  http.get(apiUrl(`/day-plans/${today}`), () => HttpResponse.json({ date: today, taskIds: [] })),
  http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
  http.get(apiUrl('/tags'), () => HttpResponse.json(tagList)),
  ...defaultTimerHandlers(),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  vi.restoreAllMocks()
  window.localStorage.clear()
  server.resetHandlers()
})
afterAll(() => server.close())

test('opens quick capture with n key on desktop but ignores n while typing in an input', async () => {
  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')

  const taskInput = await screen.findByLabelText('Yeni görev')
  await visitor.click(taskInput)
  await visitor.keyboard('not')
  expect(screen.queryByRole('dialog')).toBeNull()
  expect(taskInput).toHaveValue('not')

  taskInput.blur()
  await visitor.keyboard('n')
  expect(await screen.findByRole('dialog', { name: 'Gelen kutusuna ekle' })).toBeVisible()

  await visitor.keyboard('{Escape}')
  expect(screen.queryByRole('dialog')).toBeNull()
})

test('queues offline capture in localStorage and flushes with the same client id on online', async () => {
  let failNetwork = true
  const received: CreateTaskRequest[] = []

  server.use(
    http.post(apiUrl('/tasks'), async ({ request }) => {
      const body = await request.json() as CreateTaskRequest
      received.push(body)
      if (failNetwork) {
        return HttpResponse.error()
      }
      return HttpResponse.json(
        makeTask({ id: body.id, title: body.title, status: body.status ?? 'INBOX' }),
        { status: 201 },
      )
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/')

  expect(await screen.findByText('Bugün için görev seç')).toBeVisible()
  await visitor.keyboard('n')
  const captureInput = await screen.findByLabelText('Görev başlığı')
  await visitor.type(captureInput, 'Hocaya e-posta at{Enter}')

  expect(await screen.findByText('Bağlantı gelince eklenecek')).toBeVisible()
  const storedRaw = window.localStorage.getItem(captureQueueKey(user.id))
  expect(storedRaw).not.toBeNull()
  const stored = JSON.parse(storedRaw!) as { id: string; title: string }[]
  expect(stored).toHaveLength(1)
  expect(stored[0]?.title).toBe('Hocaya e-posta at')
  const queuedId = stored[0]!.id
  expect(received).toHaveLength(1)
  expect(received[0]?.id).toBe(queuedId)
  expect(received[0]?.status).toBe('INBOX')

  failNetwork = false
  window.dispatchEvent(new Event('online'))

  await waitFor(() => {
    expect(received).toHaveLength(2)
    expect(window.localStorage.getItem(captureQueueKey(user.id))).toBeNull()
  })
  expect(received[1]?.id).toBe(queuedId)
  expect(received[1]?.title).toBe('Hocaya e-posta at')
  expect(received[1]?.status).toBe('INBOX')
})

test('partitions offline captures by user id so Bob login never flushes Alice private task (#1)', async () => {
  let currentTokens: TokenPairResponse | null = aliceTokens
  let failTasksPost = true
  const createdByAuth: { auth: string | null; title: string }[] = []

  server.use(
    http.post(apiUrl('/auth/refresh'), () => {
      if (!currentTokens) {
        return HttpResponse.json({ detail: 'Oturum yok' }, { status: 401 })
      }
      return HttpResponse.json(currentTokens)
    }),
    http.post(apiUrl('/auth/logout'), () => {
      currentTokens = null
      return new HttpResponse(null, { status: 204 })
    }),
    http.post(apiUrl('/auth/login'), () => {
      currentTokens = bobTokens
      return HttpResponse.json(bobTokens)
    }),
    http.post(apiUrl('/tasks'), async ({ request }) => {
      const body = await request.json() as CreateTaskRequest
      createdByAuth.push({
        auth: request.headers.get('Authorization'),
        title: body.title,
      })
      if (failTasksPost) {
        return HttpResponse.error()
      }
      return HttpResponse.json(
        makeTask({ id: body.id, title: body.title, status: 'INBOX' }),
        { status: 201 },
      )
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/account')

  expect((await screen.findAllByText(/Alice/))[0]).toBeVisible()
  await visitor.keyboard('n')
  const captureInput = await screen.findByLabelText('Görev başlığı')
  await visitor.type(captureInput, 'Alice gizli notu{Enter}')
  expect(await screen.findByText('Bağlantı gelince eklenecek')).toBeVisible()
  expect(readCaptureQueue(aliceUser.id)).toHaveLength(1)
  expect(readCaptureQueue(bobUser.id)).toHaveLength(0)

  // Alice signs out, network comes back, Bob logs in.
  failTasksPost = false
  await visitor.click(screen.getByRole('button', { name: 'Çıkış yap' }))
  expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeVisible()

  await visitor.type(screen.getByLabelText('E-posta'), bobUser.email)
  await visitor.type(screen.getByLabelText('Parola'), 'gizli-parola-123')
  await visitor.click(screen.getByRole('button', { name: 'Giriş yap' }))
  expect(await screen.findByText('Bugün için görev seç')).toBeVisible()

  window.dispatchEvent(new Event('online'))
  await waitFor(() => {
    expect(readCaptureQueue(aliceUser.id)).toHaveLength(1)
  })
  expect(createdByAuth.filter((entry) => entry.auth === `Bearer ${bobTokens.accessToken}`)).toHaveLength(0)
})

test('cancels in-flight capture flush on sign-out so remaining items are never sent under next session (#1)', async () => {
  enqueueCapture(aliceUser.id, {
    id: 'alice-item-1',
    title: 'Alice ilk görev',
    createdAt: '2026-12-15T08:00:00Z',
  })
  enqueueCapture(aliceUser.id, {
    id: 'alice-item-2',
    title: 'Alice ikinci görev',
    createdAt: '2026-12-15T08:01:00Z',
  })

  const postedIds: string[] = []
  const resolvers: (() => void)[] = []
  let firstActiveStarted!: () => void
  const activePostReady = new Promise<void>((resolve) => {
    firstActiveStarted = resolve
  })

  server.use(
    http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(aliceTokens)),
    http.post(apiUrl('/auth/logout'), () => new HttpResponse(null, { status: 204 })),
    http.post(apiUrl('/tasks'), async ({ request }) => {
      const body = await request.json() as CreateTaskRequest
      postedIds.push(body.id)
      if (body.id === 'alice-item-1') {
        firstActiveStarted()
        await new Promise<void>((done) => {
          resolvers.push(done)
          request.signal.addEventListener('abort', () => done(), { once: true })
        })
      }
      return HttpResponse.json(makeTask({ id: body.id, title: body.title, status: 'INBOX' }), { status: 201 })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/account')

  await activePostReady
  expect(await screen.findByRole('button', { name: 'Çıkış yap' })).toBeVisible()
  expect(postedIds).not.toContain('alice-item-2')

  await visitor.click(screen.getByRole('button', { name: 'Çıkış yap' }))
  for (const resolve of resolvers) resolve()

  expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeVisible()
  expect(postedIds).not.toContain('alice-item-2')
  expect(readCaptureQueue(aliceUser.id).map((item) => item.id)).toContain('alice-item-2')
})

test('preserves captures enqueued while an earlier flush POST is pending (#4)', async () => {
  enqueueCapture(user.id, {
    id: 'capture-a',
    title: 'İlk çevrimdışı görev',
    createdAt: '2026-12-15T09:00:00Z',
  })

  let releaseFirstPost!: () => void
  const firstPostStarted = new Promise<void>((resolve) => {
    server.use(
      http.post(apiUrl('/tasks'), async ({ request }) => {
        const body = await request.json() as CreateTaskRequest
        if (body.id === 'capture-a') {
          resolve()
          await new Promise<void>((done) => {
            releaseFirstPost = done
          })
        }
        return HttpResponse.json(
          makeTask({ id: body.id, title: body.title, status: 'INBOX' }),
          { status: 201 },
        )
      }),
    )
  })

  const firstFlush = flushCaptureQueue(user.id)
  await firstPostStarted

  enqueueCapture(user.id, {
    id: 'capture-b',
    title: 'Flush sürerken eklenen görev',
    createdAt: '2026-12-15T09:00:05Z',
  })

  releaseFirstPost()
  const result = await firstFlush

  expect(result).toEqual({ flushed: 1, remaining: 1 })
  expect(readCaptureQueue(user.id).map((item) => item.id)).toEqual(['capture-b'])

  const secondResult = await flushCaptureQueue(user.id)
  expect(secondResult).toEqual({ flushed: 1, remaining: 0 })
  expect(readCaptureQueue(user.id)).toEqual([])
})

test('retains draft and shows an actionable error when localStorage fails during offline capture (#8)', async () => {
  server.use(
    http.post(apiUrl('/tasks'), () => HttpResponse.error()),
  )
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
    throw new DOMException('Quota exceeded', 'QuotaExceededError')
  })

  const visitor = userEvent.setup()
  disposeApp = renderApp('/')

  expect(await screen.findByText('Bugün için görev seç')).toBeVisible()
  await visitor.keyboard('n')

  const captureInput = await screen.findByLabelText('Görev başlığı')
  await visitor.type(captureInput, 'Kaybolmaması gereken taslak{Enter}')

  expect(await screen.findByRole('alert')).toHaveTextContent(CAPTURE_STORAGE_ERROR_MESSAGE)
  expect(screen.getByRole('dialog', { name: 'Gelen kutusuna ekle' })).toBeVisible()
  expect(captureInput).toHaveValue('Kaybolmaması gereken taslak')
  expect(screen.queryByText('Bağlantı gelince eklenecek')).toBeNull()
})

function recordCreates(respond: (body: CreateTaskRequest, attempt: number) => Response) {
  const received: CreateTaskRequest[] = []
  server.use(
    http.get(apiUrl('/projects'), () => HttpResponse.json([makeProject()])),
    http.post(apiUrl('/tasks'), async ({ request }) => {
      const body = await request.json() as CreateTaskRequest
      received.push(body)
      return respond(body, received.length)
    }),
  )
  return received
}

function created(body: CreateTaskRequest) {
  return HttpResponse.json(makeTask({ id: body.id, title: body.title, status: 'INBOX' }), { status: 201 })
}

async function openCapture() {
  const visitor = userEvent.setup()
  disposeApp = renderApp('/')
  expect(await screen.findByText('Bugün için görev seç')).toBeVisible()
  await visitor.keyboard('n')
  return { visitor, input: await screen.findByLabelText('Görev başlığı') }
}

test('should_complete_tag_and_project_from_suggestions_when_typing_markers', async () => {
  const received = recordCreates(created)
  const { visitor, input } = await openCapture()

  await visitor.type(input, 'Şekli yenile #ya')
  expect(await screen.findByRole('option', { name: 'Yazım' })).toBeVisible()
  await visitor.keyboard('{Enter}')
  expect(input).toHaveValue('Şekli yenile #Yazım ')
  expect(received).toHaveLength(0)

  await visitor.keyboard('@yuk')
  await visitor.click(await screen.findByRole('option', { name: 'Yüksek lisans tezi' }))
  expect(input).toHaveValue('Şekli yenile #Yazım @Yüksek lisans tezi ')
  expect(screen.getByRole('list', { name: 'Göreve eklenecekler' })).toHaveTextContent('Yüksek lisans teziYazım')

  await visitor.keyboard('{Enter}')
  await waitFor(() => expect(received).toHaveLength(1))
  expect(received[0]).toMatchObject({
    title: 'Şekli yenile',
    status: 'INBOX',
    projectId: makeProject().id,
    tagIds: ['tag-writing'],
  })
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
})

test('should_keep_the_text_in_the_title_when_markers_match_nothing', async () => {
  const received = recordCreates(created)
  const { visitor, input } = await openCapture()

  await visitor.type(input, 'PR #42 için @ahmet ile konuş{Enter}')

  await waitFor(() => expect(received).toHaveLength(1))
  expect(received[0]?.title).toBe('PR #42 için @ahmet ile konuş')
  expect(received[0]).not.toHaveProperty('projectId')
  expect(received[0]).not.toHaveProperty('tagIds')
})

test('should_close_only_the_suggestions_when_escape_is_pressed', async () => {
  recordCreates(created)
  const { visitor, input } = await openCapture()

  await visitor.type(input, 'Oku #')
  expect(await screen.findByRole('listbox', { name: 'Etiket önerileri' })).toBeVisible()
  await visitor.keyboard('{Escape}')
  expect(screen.queryByRole('listbox')).toBeNull()
  expect(input).toHaveValue('Oku #')

  await visitor.keyboard('{Escape}')
  expect(screen.queryByRole('dialog')).toBeNull()
})

test('should_send_labels_when_an_offline_capture_is_flushed', async () => {
  let offline = true
  const received = recordCreates((body) => offline ? HttpResponse.error() : created(body))
  const { visitor, input } = await openCapture()

  await visitor.type(input, 'Testi düzelt #kod')
  expect(await screen.findByRole('list', { name: 'Göreve eklenecekler' })).toHaveTextContent('Kod')
  await visitor.keyboard('{Enter}')
  expect(await screen.findByText('Bağlantı gelince eklenecek')).toBeVisible()

  offline = false
  window.dispatchEvent(new Event('online'))
  await waitFor(() => expect(received).toHaveLength(2))
  expect(received[1]).toMatchObject({ title: 'Testi düzelt', tagIds: ['tag-code'] })
})

test('should_add_the_line_as_typed_when_a_queued_label_was_deleted', async () => {
  const received = recordCreates((body, attempt) => attempt === 1
    ? HttpResponse.json({ detail: 'Invalid tags' }, { status: 422 })
    : created(body))
  enqueueCapture(user.id, {
    id: 'capture-labelled',
    title: 'Testi düzelt',
    tagIds: ['tag-gone'],
    text: 'Testi düzelt #eski',
    createdAt: '2026-12-15T09:00:00Z',
  })

  expect(await flushCaptureQueue(user.id)).toEqual({ flushed: 1, remaining: 0 })

  expect(received[1]).toEqual({ id: 'capture-labelled', title: 'Testi düzelt #eski', status: 'INBOX' })
})
