import { QueryClient } from '@tanstack/react-query'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import type { CreateMilestoneRequest, Milestone, UpdateMilestoneRequest } from '../api/milestones'
import type {
  CreateTaskRequest,
  PutDayPlanRequest,
  Task,
  UpdateProjectRequest,
  UpdateTaskRequest,
} from '../api/phase1'
import { queryKeys } from '../api/queries'
import type { TimerCommand } from '../api/timer'
import { todayInTimeZone } from '../lib/date'
import {
  apiUrl,
  defaultSettings,
  defaultTimerHandlers,
  makeMilestone,
  makeMilestoneForecast,
  makeProject,
  makeTask,
  tokens,
} from '../test/fixtures'
import { renderApp } from '../test/renderApp'

const UUIDV7_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/
const today = todayInTimeZone(defaultSettings.timeZone)

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl('/projects'), () => HttpResponse.json([makeProject()])),
  http.get(apiUrl(`/day-plans/${today}`), () => HttpResponse.json({ date: today, taskIds: [] })),
  http.get(apiUrl('/tags'), () => HttpResponse.json([])),
  ...defaultTimerHandlers(),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  vi.useRealTimers()
  server.resetHandlers()
})
afterAll(() => server.close())

test('creates a task with a client UUIDv7 id and status TODO', async () => {
  let createdBody: CreateTaskRequest | undefined
  let activeList: Task[] = []

  server.use(
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      if (statuses.includes('DONE')) return HttpResponse.json([])
      return HttpResponse.json(activeList)
    }),
    http.post(apiUrl('/tasks'), async ({ request }) => {
      createdBody = await request.json() as CreateTaskRequest
      const created = makeTask({
        id: createdBody.id,
        title: createdBody.title,
        status: createdBody.status ?? 'TODO',
      })
      activeList = [created]
      return HttpResponse.json(created, { status: 201 })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')

  const input = await screen.findByLabelText('Yeni görev')
  await visitor.type(input, 'Literatür taramasını güncelle{Enter}')

  expect(await screen.findByRole('button', { name: 'Literatür taramasını güncelle' })).toBeVisible()
  expect(createdBody?.id).toMatch(UUIDV7_PATTERN)
  expect(createdBody?.status).toBe('TODO')
  expect(createdBody?.title).toBe('Literatür taramasını güncelle')
})

test('sends If-Match on task edit and updates the task', async () => {
  let task = makeTask({ id: 'task-1', title: 'İlk başlık', version: 3 })
  let capturedIfMatch: string | null = null
  let capturedPatch: UpdateTaskRequest | undefined

  server.use(
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      if (statuses.includes('DONE')) return HttpResponse.json([])
      return HttpResponse.json([task])
    }),
    http.patch(apiUrl('/tasks/task-1'), async ({ request }) => {
      capturedIfMatch = request.headers.get('If-Match')
      capturedPatch = await request.json() as UpdateTaskRequest
      task = {
        ...task,
        title: capturedPatch.title ?? task.title,
        nextStep: capturedPatch.nextStep ?? null,
        version: task.version + 1,
      }
      return HttpResponse.json(task)
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')

  await visitor.click(await screen.findByRole('button', { name: 'İlk başlık' }))
  const titleInput = await screen.findByLabelText('Başlık')
  await visitor.clear(titleInput)
  await visitor.type(titleInput, 'Güncel başlık')
  await visitor.type(screen.getByLabelText('Sonraki adım'), 'Grafikleri ekle')
  await visitor.click(screen.getByRole('button', { name: 'Kaydet' }))

  expect(await screen.findByRole('button', { name: 'Güncel başlık' })).toBeVisible()
  expect(capturedIfMatch).toBe('3')
  expect(capturedPatch?.nextStep).toBe('Grafikleri ekle')
})

test('should_keep_task_draft_and_pin_the_reviewed_version_across_refetches', async () => {
  const tag = { id: 'draft-tag', name: 'Yazım', color: '#3D3A8C', version: 1 }
  const item = { id: 'item-a', text: 'Eski madde', done: false }
  let task = makeTask({ id: 'task-conflict', title: 'Eski başlık', checklist: [item], version: 2 })
  const attempts: { version: string | null; patch: UpdateTaskRequest }[] = []
  const queryClient = new QueryClient()

  server.use(
    http.get(apiUrl('/tags'), () => HttpResponse.json([tag])),
    http.get(apiUrl('/tasks'), ({ request }) => HttpResponse.json(
      new URL(request.url).searchParams.getAll('status').includes(task.status) ? [task] : [],
    )),
    http.patch(apiUrl('/tasks/task-conflict'), async ({ request }) => {
      const version = request.headers.get('If-Match')
      attempts.push({ version, patch: await request.json() as UpdateTaskRequest })
      return HttpResponse.json({ serverVersion: task.version }, {
        status: 409,
        headers: { 'Content-Type': 'application/problem+json' },
      })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks', queryClient)

  await visitor.click(await screen.findByRole('button', { name: 'Eski başlık' }))
  const sheet = within(screen.getByRole('dialog', { name: 'Görevi düzenle' }))
  const firstItem = sheet.getByRole('textbox', { name: 'Liste maddesi 1' })
  await visitor.clear(firstItem)
  await visitor.type(firstItem, 'Taslak madde')
  await visitor.click(await sheet.findByRole('button', { name: 'Yazım' }))

  task = { ...task, title: 'Sunucudaki başlık', checklist: [{ ...item, text: 'Sunucu maddesi' }], version: 4 }
  await act(() => queryClient.invalidateQueries({ queryKey: queryKeys.allTasks }))
  expect(await screen.findByText('Sunucudaki başlık')).toBeInTheDocument()
  expect(sheet.getByRole('textbox', { name: 'Liste maddesi 1' })).toHaveValue('Taslak madde')
  expect(sheet.getByRole('button', { name: 'Yazım', pressed: true })).toBeVisible()
  await visitor.click(sheet.getByRole('button', { name: 'Kaydet' }))

  expect(await sheet.findByText('Bu kayıt başka yerde değişti')).toBeVisible()
  expect(await sheet.findByText('Sunucu maddesi')).toBeVisible()
  expect(attempts[0]).toMatchObject({
    version: '2', patch: { checklist: [{ ...item, text: 'Taslak madde' }], tagIds: [tag.id] },
  })

  task = { ...task, status: 'INBOX', title: 'Son sunucu başlığı', tagIds: [tag.id], version: 5 }
  await act(() => queryClient.invalidateQueries({ queryKey: queryKeys.allTasks }))
  expect(sheet.getByLabelText('Başlık')).toHaveValue('Eski başlık')
  await visitor.click(sheet.getByRole('button', { name: 'Benimkini kaydet' }))

  expect(await sheet.findByText('Son sunucu başlığı')).toBeVisible()
  expect(attempts[1]).toMatchObject({
    version: '4', patch: { checklist: [{ ...item, text: 'Taslak madde' }], tagIds: [tag.id] },
  })
  await visitor.click(sheet.getByRole('button', { name: 'Sunucudaki hâli yükle' }))
  expect(sheet.getByLabelText('Başlık')).toHaveValue('Son sunucu başlığı')
  expect(sheet.getByLabelText('Durum')).toHaveValue('INBOX')
  expect(sheet.getByRole('textbox', { name: 'Liste maddesi 1' })).toHaveValue('Sunucu maddesi')
  expect(sheet.getByRole('button', { name: 'Yazım', pressed: true })).toBeVisible()
  expect(sheet.queryByText('Bu kayıt başka yerde değişti')).toBeNull()
})

test('disables Bugüne ekle when day-plan GET fails and only enables after a successful load (#3)', async () => {
  let failPlan = true
  const putBodies: PutDayPlanRequest[] = []
  const task = makeTask({ id: 'task-a', title: 'Deney raporu' })

  server.use(
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      if (statuses.includes('DONE')) return HttpResponse.json([])
      return HttpResponse.json([task])
    }),
    http.get(apiUrl(`/day-plans/${today}`), () => {
      if (failPlan) {
        return HttpResponse.json({ detail: 'Plan okunamadı' }, { status: 500 })
      }
      return HttpResponse.json({ date: today, taskIds: ['already-planned'] })
    }),
    http.put(apiUrl(`/day-plans/${today}`), async ({ request }) => {
      const body = await request.json() as PutDayPlanRequest
      putBodies.push(body)
      return HttpResponse.json({ date: today, taskIds: body.taskIds })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')

  expect(await screen.findByRole('button', { name: 'Deney raporu' })).toBeVisible()
  expect(await screen.findByRole('alert')).toHaveTextContent('Plan okunamadı')
  const addButton = screen.getByRole('button', { name: 'Bugüne ekle' })
  expect(addButton).toBeDisabled()
  expect(putBodies).toHaveLength(0)

  failPlan = false
  await visitor.click(screen.getByRole('button', { name: 'Tekrar dene' }))

  await waitFor(() => {
    expect(screen.getByRole('button', { name: 'Bugüne ekle' })).toBeEnabled()
  })

  await visitor.click(screen.getByRole('button', { name: 'Bugüne ekle' }))
  await waitFor(() => {
    expect(putBodies).toEqual([{ taskIds: ['already-planned', 'task-a'] }])
  })
})

test('serializes rapid Bugüne ekle clicks per date so earlier PUT never erases later additions (#6)', async () => {
  const taskA = makeTask({ id: 'task-a', title: 'Görev A' })
  const taskB = makeTask({ id: 'task-b', title: 'Görev B' })
  let serverPlan = ['existing']
  const putHistory: PutDayPlanRequest[] = []
  let activePutCount = 0
  let maxConcurrentPuts = 0
  let releaseFirstPut!: () => void

  const firstPutStarted = new Promise<void>((resolve) => {
    server.use(
      http.get(apiUrl('/tasks'), ({ request }) => {
        const statuses = new URL(request.url).searchParams.getAll('status')
        if (statuses.includes('DONE')) return HttpResponse.json([])
        return HttpResponse.json([taskA, taskB])
      }),
      http.get(apiUrl(`/day-plans/${today}`), () =>
        HttpResponse.json({ date: today, taskIds: serverPlan }),
      ),
      http.put(apiUrl(`/day-plans/${today}`), async ({ request }) => {
        const body = await request.json() as PutDayPlanRequest
        activePutCount += 1
        maxConcurrentPuts = Math.max(maxConcurrentPuts, activePutCount)
        putHistory.push(body)

        if (putHistory.length === 1) {
          resolve()
          await new Promise<void>((done) => {
            releaseFirstPut = done
          })
        }

        serverPlan = body.taskIds
        activePutCount -= 1
        return HttpResponse.json({ date: today, taskIds: serverPlan })
      }),
    )
  })

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')

  await waitFor(() => {
    const buttons = screen.getAllByRole('button', { name: 'Bugüne ekle' })
    expect(buttons).toHaveLength(2)
    expect(buttons[0]).toBeEnabled()
    expect(buttons[1]).toBeEnabled()
  })

  const addButtons = screen.getAllByRole('button', { name: 'Bugüne ekle' })
  await visitor.click(addButtons[0]!)
  await firstPutStarted

  // Click second task while first PUT is still in flight.
  await visitor.click(addButtons[1]!)
  expect(putHistory).toHaveLength(1)
  expect(putHistory[0]).toEqual({ taskIds: ['existing', 'task-a'] })

  releaseFirstPut()

  await waitFor(() => {
    expect(putHistory).toHaveLength(2)
  })
  expect(maxConcurrentPuts).toBe(1)
  expect(putHistory[1]).toEqual({ taskIds: ['existing', 'task-a', 'task-b'] })
  expect(serverPlan).toEqual(['existing', 'task-a', 'task-b'])
})

test('resets project edit draft on 409 conflict instead of overwriting newer server changes (#7)', async () => {
  let project = makeProject({ id: 'proj-1', name: 'İlk proje', color: '#3D3A8C', version: 1 })
  const patches: { ifMatch: string | null; body: UpdateProjectRequest }[] = []

  server.use(
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    http.get(apiUrl('/projects'), () => HttpResponse.json([project])),
    http.patch(apiUrl('/projects/proj-1'), async ({ request }) => {
      const body = await request.json() as UpdateProjectRequest
      const ifMatch = request.headers.get('If-Match')
      patches.push({ ifMatch, body })

      if (ifMatch === '1') {
        project = { ...project, name: 'Başkasının projesi', color: '#C2486F', version: 2 }
        return HttpResponse.json(
          { detail: 'Sürüm çakışması', serverVersion: 2 },
          { status: 409, headers: { 'Content-Type': 'application/problem+json' } },
        )
      }

      project = {
        ...project,
        name: body.name ?? project.name,
        color: body.color ?? project.color,
        version: project.version + 1,
      }
      return HttpResponse.json(project)
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')

  await visitor.click(await screen.findByRole('button', { name: 'Projeler' }))
  await visitor.click(screen.getByRole('button', { name: 'İlk proje düzenle' }))

  const nameInput = screen.getByLabelText('Proje adı')
  await visitor.clear(nameInput)
  await visitor.type(nameInput, 'Eski taslak adı')
  await visitor.click(screen.getByRole('button', { name: 'Kaydet' }))

  expect(await screen.findByRole('status')).toHaveTextContent(
    'Bu proje başka bir yerde değişti, son hali yüklendi',
  )

  await waitFor(() => {
    expect(screen.getByLabelText('Proje adı')).toHaveValue('Başkasının projesi')
  })

  // Pressing Kaydet now cannot overwrite with the stale draft from version 1.
  await visitor.click(screen.getByRole('button', { name: 'Kaydet' }))
  await waitFor(() => {
    expect(patches).toHaveLength(2)
  })
  expect(patches[0]).toEqual({
    ifMatch: '1',
    body: { name: 'Eski taslak adı', color: '#3D3A8C' },
  })
  expect(patches[1]).toEqual({
    ifMatch: '2',
    body: { name: 'Başkasının projesi', color: '#C2486F' },
  })
})

test('refuses day-plan reads and writes when settings fail so fallback Istanbul date is never writable (#9)', async () => {
  const dayPlanRequests: string[] = []
  const task = makeTask({ id: 'task-tz', title: 'Saat dilimi testi' })

  server.use(
    http.get(apiUrl('/settings'), () =>
      HttpResponse.json({ detail: 'Ayarlar alınamadı' }, { status: 500 }),
    ),
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      if (statuses.includes('DONE')) return HttpResponse.json([])
      return HttpResponse.json([task])
    }),
    http.get(apiUrl('/day-plans/:date'), ({ params }) => {
      dayPlanRequests.push(`GET ${String(params.date)}`)
      return HttpResponse.json({ date: String(params.date), taskIds: [] })
    }),
    http.put(apiUrl('/day-plans/:date'), ({ params }) => {
      dayPlanRequests.push(`PUT ${String(params.date)}`)
      return HttpResponse.json({ date: String(params.date), taskIds: [] })
    }),
  )

  disposeApp = renderApp('/tasks')

  expect(await screen.findByRole('button', { name: 'Saat dilimi testi' })).toBeVisible()
  expect(await screen.findByRole('alert')).toHaveTextContent('Ayarlar alınamadı')
  expect(screen.getByRole('button', { name: 'Bugüne ekle' })).toBeDisabled()
  expect(dayPlanRequests).toEqual([])
})

test('task row menu 5 dakika başla sends a 300s focus START for that task', async () => {
  const task = makeTask({ id: 'task-row-5m', title: 'Kaynakça taraması', status: 'TODO' })
  const commands: TimerCommand[] = []

  server.use(
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      if (statuses.includes('DONE')) return HttpResponse.json([])
      return HttpResponse.json([task])
    }),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      const cmd = await request.json() as TimerCommand
      commands.push(cmd)
      return HttpResponse.json({
        version: 2,
        status: 'RUNNING',
        phase: 'FOCUS',
        sessionId: cmd.sessionId ?? null,
        taskId: cmd.taskId ?? null,
        startedAt: new Date().toISOString(),
        endsAt: new Date(Date.now() + 300_000).toISOString(),
        pausedRemainingSeconds: null,
        focusedSeconds: 0,
        cycleIndex: 0,
        suggestedNextPhase: 'FOCUS',
        lastCompletedSessionId: null,
        segments: [],
        segmentStartedAt: new Date().toISOString(),
        intent: null,
        longBreakEvery: 4,
        serverTime: new Date().toISOString(),
      })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')

  await visitor.click(await screen.findByRole('button', { name: 'Kaynakça taraması menüsü' }))
  await visitor.click(screen.getByRole('menuitem', { name: '5 dakika başla' }))

  await waitFor(() => {
    expect(commands).toHaveLength(1)
  })
  expect(commands[0]?.type).toBe('START')
  expect(commands[0]?.phase).toBe('FOCUS')
  expect(commands[0]?.durationSeconds).toBe(300)
  expect(commands[0]?.taskId).toBe(task.id)
})

test('should_save_waiting_details_when_status_changes_to_waiting', async () => {
  let task = makeTask({ id: 'task-follow-up', title: 'Danışman görüşü', version: 3 })
  let ifMatch: string | null = null
  server.use(
    http.get(apiUrl('/tasks'), ({ request }) => HttpResponse.json(
      new URL(request.url).searchParams.getAll('status').includes(task.status) ? [task] : [],
    )),
    http.patch(apiUrl('/tasks/task-follow-up'), async ({ request }) => {
      ifMatch = request.headers.get('If-Match')
      const patch = await request.json() as UpdateTaskRequest
      task = makeTask({ ...task, status: patch.status, waitingOn: patch.waitingOn, followUpOn: patch.followUpOn, version: 4 })
      return HttpResponse.json(task)
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')

  await visitor.click(await screen.findByRole('button', { name: task.title }))
  expect(screen.queryByLabelText('Ne bekleniyor?')).toBeNull()
  await visitor.selectOptions(screen.getByLabelText('Durum'), 'WAITING')
  expect(screen.getByLabelText('Ne bekleniyor?')).toHaveAttribute('maxlength', '200')
  await visitor.type(screen.getByLabelText('Ne bekleniyor?'), 'Bölüm 2 hakkında görüş')
  await visitor.type(screen.getByLabelText('Takip tarihi'), '2026-12-21')
  await visitor.click(screen.getByRole('button', { name: 'Kaydet' }))

  const waiting = await screen.findByRole('region', { name: 'Bekleniyor' })
  expect(waiting).toHaveTextContent('Bölüm 2 hakkında görüş')
  expect(waiting).toHaveTextContent('takip: 21 Aralık')
  expect(ifMatch).toBe('3')
})

test('should_replace_checklist_and_tags_when_task_sheet_saves', async () => {
  const tag = { id: 'tag-writing', name: 'Yazım', color: '#3D3A8C', version: 1 }
  let task = makeTask({
    id: 'task-checklist',
    title: 'Kaynakçayı tamamla',
    checklist: [
      { id: '01940000-0000-7000-8000-000000000201', text: 'İlk kaynak', done: false },
      { id: '01940000-0000-7000-8000-000000000202', text: 'Silinecek kaynak', done: true },
    ],
    version: 8,
  })
  const untagged = makeTask({ id: 'untagged', title: 'Etiketsiz görev' })
  let saved: { ifMatch: string | null; patch: UpdateTaskRequest } | undefined
  server.use(
    http.get(apiUrl('/tags'), () => HttpResponse.json([tag])),
    http.get(apiUrl('/tasks'), ({ request }) => HttpResponse.json(
      new URL(request.url).searchParams.getAll('status').includes(task.status) ? [task, untagged] : [],
    )),
    http.patch(apiUrl('/tasks/task-checklist'), async ({ request }) => {
      const patch = await request.json() as UpdateTaskRequest
      saved = { ifMatch: request.headers.get('If-Match'), patch }
      task = { ...task, checklist: patch.checklist ?? [], tagIds: patch.tagIds ?? [], version: 9 }
      return HttpResponse.json(task)
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')
  await visitor.click(await screen.findByRole('button', { name: task.title }))
  const sheet = within(screen.getByRole('dialog', { name: 'Görevi düzenle' }))
  await visitor.click(sheet.getByRole('checkbox', { name: 'İlk kaynak tamamlandı' }))
  const firstItem = sheet.getByRole('textbox', { name: 'Liste maddesi 1' })
  expect(firstItem).toHaveAttribute('maxlength', '200')
  await visitor.clear(firstItem)
  await visitor.type(firstItem, 'Düzeltilen kaynak')
  await visitor.click(sheet.getByRole('button', { name: 'Silinecek kaynak sil' }))
  await visitor.type(sheet.getByLabelText('Yeni liste maddesi'), 'Yeni kaynak{Enter}')
  expect(saved).toBeUndefined()
  await visitor.click(sheet.getByRole('button', { name: 'Yazım' }))
  await visitor.click(sheet.getByRole('button', { name: 'Kaydet' }))

  await waitFor(() => expect(saved).toBeDefined())
  expect(saved?.ifMatch).toBe('8')
  expect(saved?.patch.tagIds).toEqual([tag.id])
  expect(saved?.patch.checklist).toEqual([
    { id: '01940000-0000-7000-8000-000000000201', text: 'Düzeltilen kaynak', done: true },
    { id: saved?.patch.checklist?.[1]?.id, text: 'Yeni kaynak', done: false },
  ])
  expect(saved?.patch.checklist?.[1]?.id).toMatch(UUIDV7_PATTERN)

  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
  expect(await screen.findByRole('button', { name: untagged.title })).toBeVisible()
  const filters = within(screen.getByRole('group', { name: 'Etiket filtresi' }))
  await visitor.click(filters.getByRole('button', { name: 'Yazım' }))
  expect(screen.getByRole('button', { name: task.title })).toBeVisible()
  expect(screen.queryByRole('button', { name: untagged.title })).toBeNull()
  await visitor.click(filters.getByRole('button', { name: 'Tümü' }))
  expect(screen.getByRole('button', { name: untagged.title })).toBeVisible()

  await visitor.click(screen.getByRole('button', { name: task.title }))
  const reopened = within(screen.getByRole('dialog', { name: 'Görevi düzenle' }))
  await visitor.click(reopened.getByRole('button', { name: 'Yazım', pressed: true }))
  await visitor.click(reopened.getByRole('button', { name: 'Kaydet' }))
  await waitFor(() => expect(saved?.patch.tagIds).toEqual([]))
  expect(saved?.ifMatch).toBe('9')
})

test('should_refresh_fresh_cached_tags_on_open_and_preserve_unlisted_assignments', async () => {
  const writing = { id: 'writing', name: 'Yazım', color: '#3D3A8C', version: 1 }
  const reading = { id: 'reading', name: 'Okuma', color: '#8C5A2E', version: 1 }
  const task = makeTask({ title: 'Etiketli görev', tagIds: ['unlisted'] })
  const queryClient = new QueryClient({ defaultOptions: { queries: { staleTime: Infinity } } })
  queryClient.setQueryData(queryKeys.tags, [writing])
  let patch: UpdateTaskRequest | undefined
  let finishTagRefresh!: () => void
  const refreshing = new Promise<void>((resolve) => { finishTagRefresh = resolve })

  server.use(
    http.get(apiUrl('/tags'), async () => {
      await refreshing
      return HttpResponse.json([writing, reading])
    }),
    http.get(apiUrl('/tasks'), ({ request }) => HttpResponse.json(
      new URL(request.url).searchParams.getAll('status').includes(task.status) ? [task] : [],
    )),
    http.patch(apiUrl('/tasks/:id'), async ({ request }) => {
      patch = await request.json() as UpdateTaskRequest
      return HttpResponse.json({ ...task, tagIds: patch.tagIds, version: 2 })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks', queryClient)
  await visitor.click(await screen.findByRole('button', { name: task.title }))
  const sheet = within(screen.getByRole('dialog', { name: 'Görevi düzenle' }))
  try {
    expect(sheet.getByRole('button', { name: 'Yazım' })).toBeDisabled()
  } finally {
    finishTagRefresh()
  }
  await visitor.click(await sheet.findByRole('button', { name: 'Okuma' }))
  await visitor.click(sheet.getByRole('button', { name: 'Kaydet' }))
  await waitFor(() => expect(patch?.tagIds).toEqual(['unlisted', 'reading']))
})

test('should_append_pending_checklist_text_on_save', async () => {
  const item = { id: 'item-a', text: 'İlk madde', done: true }
  const task = makeTask({ checklist: [item] })
  let patch: UpdateTaskRequest | undefined
  server.use(
    http.get(apiUrl('/tasks'), ({ request }) => HttpResponse.json(
      new URL(request.url).searchParams.getAll('status').includes(task.status) ? [task] : [],
    )),
    http.patch(apiUrl('/tasks/:id'), async ({ request }) => {
      patch = await request.json() as UpdateTaskRequest
      return HttpResponse.json({ ...task, checklist: patch.checklist, version: 2 })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')
  await visitor.click(await screen.findByRole('button', { name: task.title }))
  const sheet = within(screen.getByRole('dialog', { name: 'Görevi düzenle' }))
  await visitor.type(sheet.getByLabelText('Yeni liste maddesi'), '  Son madde  ')
  await visitor.click(sheet.getByRole('button', { name: 'Kaydet' }))

  await waitFor(() => expect(patch?.checklist).toEqual([
    item,
    { id: expect.stringMatching(UUIDV7_PATTERN) as string, text: 'Son madde', done: false },
  ]))
})

test('should_disable_the_entire_task_form_during_a_save', async () => {
  const task = makeTask({ status: 'WAITING', followUpOn: '2026-12-20' })
  let finishSave!: () => void
  const pending = new Promise<void>((resolve) => { finishSave = resolve })
  server.use(
    http.get(apiUrl('/tasks'), ({ request }) => HttpResponse.json(
      new URL(request.url).searchParams.getAll('status').includes(task.status) ? [task] : [],
    )),
    http.patch(apiUrl('/tasks/:id'), async () => {
      await pending
      return HttpResponse.json({ ...task, version: 2 })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')
  await visitor.click(await screen.findByRole('button', { name: task.title }))
  const sheet = within(screen.getByRole('dialog', { name: 'Görevi düzenle' }))
  await visitor.click(sheet.getByRole('button', { name: 'Kaydet' }))
  try {
    expect(await sheet.findByRole('button', { name: 'Kaydediliyor…' })).toBeDisabled()
    for (const label of ['Başlık', 'Proje', 'Durum', 'Ne bekleniyor?', 'Takip tarihi', 'Notlar', 'Yeni liste maddesi']) {
      expect(sheet.getByLabelText(label)).toBeDisabled()
    }
    expect(sheet.getByRole('button', { name: 'Görevi sil' })).toBeDisabled()
  } finally {
    finishSave()
  }
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
})

test('should_show_follow_up_status_instead_of_planning_a_future_waiting_task', async () => {
  const future = makeTask({ id: 'future-task', status: 'WAITING', followUpOn: '2099-01-01' })
  const due = makeTask({ id: 'due-task', title: 'Takibi gelen görev', status: 'WAITING', followUpOn: '2000-01-01' })
  server.use(
    http.get(apiUrl('/tasks'), ({ request }) => HttpResponse.json(
      new URL(request.url).searchParams.getAll('status').includes('WAITING') ? [future, due] : [],
    )),
  )
  disposeApp = renderApp('/tasks')

  const waiting = within(await screen.findByRole('region', { name: 'Bekleniyor' }))
  const [futureRow, dueRow] = waiting.getAllByRole('listitem')
  expect(await within(futureRow!).findByText('Takipte')).toBeVisible()
  expect(within(futureRow!).queryByRole('button', { name: 'Bugüne ekle' })).toBeNull()
  expect(within(dueRow!).getByRole('button', { name: 'Bugüne ekle' })).toBeVisible()
})

test('should_focus_the_waiting_task_menu_with_the_keyboard_and_restore_focus_on_escape', async () => {
  const task = makeTask({ status: 'WAITING' })
  server.use(
    http.get(apiUrl('/tasks'), ({ request }) => HttpResponse.json(
      new URL(request.url).searchParams.getAll('status').includes(task.status) ? [task] : [],
    )),
  )
  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')
  const trigger = await screen.findByRole('button', { name: `${task.title} menüsü` })

  trigger.focus()
  await visitor.keyboard('{Enter}')
  const entry = screen.getByRole('menuitem', { name: '5 dakika başla' })
  expect(entry).toHaveFocus()
  expect(entry).toHaveAttribute('tabindex', '-1')
  await visitor.keyboard('{ArrowDown}{ArrowUp}')
  expect(entry).toHaveFocus()
  await visitor.keyboard('{Escape}')
  expect(screen.queryByRole('menu')).toBeNull()
  expect(trigger).toHaveFocus()
  await visitor.keyboard('{ArrowDown}')
  expect(screen.getByRole('menuitem', { name: '5 dakika başla' })).toHaveFocus()
})

test('should_move_focus_to_the_next_previous_or_new_checklist_item_after_removal', async () => {
  const task = makeTask({
    checklist: [
      { id: 'first', text: 'İlk madde', done: false },
      { id: 'middle', text: 'Orta madde', done: false },
      { id: 'last', text: 'Son madde', done: false },
    ],
  })
  server.use(
    http.get(apiUrl('/tasks'), ({ request }) => HttpResponse.json(
      new URL(request.url).searchParams.getAll('status').includes(task.status) ? [task] : [],
    )),
  )
  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')
  await visitor.click(await screen.findByRole('button', { name: task.title }))
  const sheet = within(screen.getByRole('dialog', { name: 'Görevi düzenle' }))

  sheet.getByRole('button', { name: 'Orta madde sil' }).focus()
  await visitor.keyboard('{Enter}')
  const next = sheet.getByRole('textbox', { name: 'Liste maddesi 2' })
  expect(next).toHaveFocus()
  expect(next).toHaveValue('Son madde')
  await visitor.tab()
  expect(sheet.getByRole('button', { name: 'Son madde sil' })).toHaveFocus()
  await visitor.keyboard('{Enter}')
  expect(sheet.getByRole('textbox', { name: 'Liste maddesi 1' })).toHaveFocus()
  await visitor.tab()
  await visitor.keyboard('{Enter}')
  expect(sheet.getByLabelText('Yeni liste maddesi')).toHaveFocus()
})

test('should_show_estimate_progress_on_task_rows_and_clear_milestone_when_project_changes', async () => {
  const p1 = makeProject({ id: '01940000-0000-7000-8000-000000000001', name: 'Tez' })
  const p2 = makeProject({ id: '01940000-0000-7000-8000-000000000002', name: 'Makale' })
  const m1 = makeMilestone({ id: '01940000-0000-7000-8000-000000000501', projectId: p1.id, title: 'Bölüm 3' })
  let task = makeTask({
    id: 'task-est',
    title: 'Deney analizi',
    projectId: p1.id,
    milestoneId: m1.id,
    focusedSeconds: 4800,
    estimateMinutes: 180,
    version: 2,
  })
  const patches: UpdateTaskRequest[] = []

  server.use(
    http.get(apiUrl('/projects'), () => HttpResponse.json([p1, p2])),
    http.get(apiUrl('/milestones'), ({ request }) => {
      const projectId = new URL(request.url).searchParams.get('projectId')
      return HttpResponse.json(projectId === p1.id ? [m1] : [])
    }),
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      return HttpResponse.json(statuses.includes(task.status) ? [task] : [])
    }),
    http.patch(apiUrl('/tasks/task-est'), async ({ request }) => {
      const patch = await request.json() as UpdateTaskRequest
      patches.push(patch)
      task = {
        ...task,
        projectId: patch.projectId === undefined ? task.projectId : patch.projectId,
        milestoneId: patch.milestoneId === undefined ? task.milestoneId : patch.milestoneId,
        estimateMinutes: patch.estimateMinutes === undefined ? task.estimateMinutes : patch.estimateMinutes,
        version: task.version + 1,
      }
      return HttpResponse.json(task)
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')

  expect(await screen.findByText('1 sa 20 dk / 3 sa')).toBeVisible()
  await visitor.click(screen.getByRole('button', { name: 'Deney analizi' }))
  const sheet = within(screen.getByRole('dialog', { name: 'Görevi düzenle' }))

  expect(sheet.getByLabelText('Tahmini süre (dk / sa)')).toHaveValue('180')
  expect(await sheet.findByRole('option', { name: 'Bölüm 3' })).toBeInTheDocument()
  expect(sheet.getByLabelText('Kilometre taşı')).toHaveValue(m1.id)

  await visitor.clear(sheet.getByLabelText('Tahmini süre (dk / sa)'))
  await visitor.type(sheet.getByLabelText('Tahmini süre (dk / sa)'), '240')
  await visitor.selectOptions(sheet.getByLabelText('Proje'), p2.id)
  expect(sheet.getByLabelText('Kilometre taşı')).toHaveValue('')
  await visitor.click(sheet.getByRole('button', { name: 'Kaydet' }))

  await waitFor(() => expect(patches).toHaveLength(1))
  expect(patches[0]).toMatchObject({
    projectId: p2.id,
    milestoneId: null,
    estimateMinutes: 240,
  })
})

test('should_manage_milestones_and_link_tasks_from_selected_project_block', async () => {
  const project = makeProject({ id: '01940000-0000-7000-8000-000000000001', name: 'Tez' })
  let tasks = [
    makeTask({ id: 't-open', projectId: project.id, title: 'Yöntem bölümü', milestoneId: null, version: 1 }),
  ]
  let milestones: Milestone[] = [
    makeMilestone({
      id: 'm-complete',
      projectId: project.id,
      title: 'Literatür özeti',
      dueOn: '2026-12-20',
      estimateHours: 5,
      version: 1,
      forecast: makeMilestoneForecast({
        status: 'COMPLETE',
        daysLeft: 4,
        focusedSeconds: 18000,
        remainingSeconds: 0,
        linkedTasks: 1,
        openTasks: 0,
      }),
    }),
  ]
  let createdBody: CreateMilestoneRequest | undefined
  let deletedIfMatch: string | null = null
  const milestonePatches: { id: string; ifMatch: string | null; body: UpdateMilestoneRequest }[] = []
  const taskPatches: { id: string; body: UpdateTaskRequest }[] = []

  server.use(
    http.get(apiUrl('/projects'), () => HttpResponse.json([project])),
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      return HttpResponse.json(tasks.filter((task) => statuses.includes(task.status)))
    }),
    http.get(apiUrl('/milestones'), () => HttpResponse.json(milestones)),
    http.post(apiUrl('/milestones'), async ({ request }) => {
      createdBody = await request.json() as CreateMilestoneRequest
      const created = makeMilestone({
        id: createdBody.id,
        projectId: createdBody.projectId,
        title: createdBody.title,
        dueOn: createdBody.dueOn,
        estimateHours: createdBody.estimateHours ?? null,
        version: 0,
        forecast: makeMilestoneForecast({
          status: 'BEHIND',
          daysLeft: 10,
          gapSeconds: -7200,
          focusedSeconds: 0,
          linkedTasks: 0,
          openTasks: 0,
        }),
      })
      milestones = [...milestones, created]
      return HttpResponse.json(created, { status: 201 })
    }),
    http.patch(apiUrl('/milestones/:id'), async ({ params, request }) => {
      const id = String(params.id)
      const body = await request.json() as UpdateMilestoneRequest
      milestonePatches.push({ id, ifMatch: request.headers.get('if-match'), body })
      milestones = milestones.map((item) =>
        item.id === id
          ? {
              ...item,
              doneAt: body.done === true ? '2026-12-16T10:00:00Z' : body.done === false ? null : item.doneAt,
              version: item.version + 1,
              forecast: body.done === true
                ? makeMilestoneForecast({ status: 'DONE', basis: null, remainingSeconds: null, demandSeconds: null, capacitySeconds: null, gapSeconds: null })
                : item.forecast,
            }
          : item,
      )
      return HttpResponse.json(milestones.find((item) => item.id === id))
    }),
    http.delete(apiUrl('/milestones/:id'), ({ params, request }) => {
      deletedIfMatch = request.headers.get('if-match')
      milestones = milestones.filter((item) => item.id !== String(params.id))
      return new HttpResponse(null, { status: 204 })
    }),
    http.patch(apiUrl('/tasks/:id'), async ({ params, request }) => {
      const id = String(params.id)
      const body = await request.json() as UpdateTaskRequest
      taskPatches.push({ id, body })
      tasks = tasks.map((item) =>
        item.id === id
          ? { ...item, milestoneId: body.milestoneId ?? null, version: item.version + 1 }
          : item,
      )
      if (body.milestoneId) {
        milestones = milestones.map((item) =>
          item.id === body.milestoneId
            ? { ...item, forecast: { ...item.forecast, linkedTasks: 1, openTasks: 1 } }
            : item,
        )
      }
      return HttpResponse.json(tasks.find((item) => item.id === id))
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')

  await visitor.click(await screen.findByRole('button', { name: 'Tez' }))
  const block = await screen.findByRole('region', { name: 'Kilometre taşları' })
  expect(within(block).getByText('Literatür özeti')).toBeVisible()
  expect(within(block).getByText('4 gün kaldı, bitti mi?')).toBeVisible()
  expect(within(block).getByRole('progressbar', { name: 'Literatür özeti ilerlemesi' })).toBeVisible()

  // Mark COMPLETE milestone done directly from the row button
  await visitor.click(within(block).getByRole('button', { name: 'Tamamlandı işaretle' }))
  await waitFor(() => expect(milestonePatches).toHaveLength(1))
  expect(milestonePatches[0]).toEqual({ id: 'm-complete', ifMatch: '1', body: { done: true } })

  // Create a new milestone
  await visitor.click(within(block).getByRole('button', { name: 'Kilometre taşı ekle' }))
  const createDialog = within(screen.getByRole('dialog', { name: 'Yeni kilometre taşı' }))
  await visitor.type(createDialog.getByLabelText('Başlık'), 'Bölüm 4 taslağı')
  await visitor.type(createDialog.getByLabelText('Son tarih'), '2026-12-26')
  await visitor.type(createDialog.getByLabelText('Tahmini süre (saat)'), '12')
  await visitor.click(createDialog.getByRole('button', { name: 'Kaydet' }))

  await waitFor(() => expect(createdBody).toBeDefined())
  expect(createdBody?.id).toMatch(UUIDV7_PATTERN)
  expect(createdBody).toMatchObject({
    projectId: project.id,
    title: 'Bölüm 4 taslağı',
    dueOn: '2026-12-26',
    estimateHours: 12,
  })

  // Open the created milestone, verify empty-links warning, link an open task, then delete
  await visitor.click(await within(block).findByRole('button', { name: 'Bölüm 4 taslağı' }))
  const editDialog = within(screen.getByRole('dialog', { name: 'Kilometre taşını düzenle' }))
  expect(editDialog.getByText('Bağlı görev yok — ilerleme görünmez')).toBeVisible()
  await visitor.click(editDialog.getByRole('checkbox', { name: 'Yöntem bölümü' }))

  await waitFor(() => expect(taskPatches).toHaveLength(1))
  expect(taskPatches[0]).toEqual({ id: 't-open', body: { milestoneId: createdBody?.id } })
  await waitFor(() => expect(editDialog.queryByText('Bağlı görev yok — ilerleme görünmez')).toBeNull())

  await visitor.click(editDialog.getByRole('button', { name: 'Kilometre taşını sil' }))
  await visitor.click(editDialog.getByRole('button', { name: 'Silmeyi onayla' }))
  await waitFor(() => expect(deletedIfMatch).toBe('0'))
})

test('should_showMilestonesUnderAllAcceptHourEstimatesAndShowProjectWordCounts', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T12:00:00Z'))

  const project = makeProject({ id: '01940000-0000-7000-8000-000000000001', name: 'Tez' })
  const milestone = makeMilestone({
    id: 'm-words',
    projectId: project.id,
    title: 'Taslak teslimi',
    dueOn: '2026-12-28',
    estimateHours: 20,
    targetWords: 20000,
    forecast: makeMilestoneForecast({
      words: { latest: 12400, target: 20000 },
    }),
  })
  const task = makeTask({
    id: 't-hours',
    title: 'Bulgular yazımı',
    projectId: project.id,
    estimateMinutes: null,
    version: 1,
  })
  const taskPatches: UpdateTaskRequest[] = []

  server.use(
    http.get(apiUrl('/day-plans/:date'), ({ params }) =>
      HttpResponse.json({ date: String(params.date), taskIds: [] }),
    ),
    http.get(apiUrl('/projects'), () => HttpResponse.json([project])),
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      return HttpResponse.json(statuses.includes('TODO') ? [task] : [])
    }),
    http.get(apiUrl('/milestones'), () => HttpResponse.json([milestone])),
    http.get(apiUrl(`/projects/${project.id}/word-counts`), () =>
      HttpResponse.json({
        projectId: project.id,
        baselineBeforeFrom: null,
        points: [
          {
            id: 'wc-1',
            projectId: project.id,
            countedAt: '2026-12-15T07:00:00Z',
            words: 12000,
            source: 'texcount',
          },
          {
            id: 'wc-2',
            projectId: project.id,
            countedAt: '2026-12-15T11:00:00Z',
            words: 12400,
            source: 'texcount',
          },
        ],
        change: { latest: 12400, baseline: 12000, delta: 400, fromFirst: true },
      }),
    ),
    http.patch(apiUrl('/tasks/:id'), async ({ request }) => {
      const patch = await request.json() as UpdateTaskRequest
      taskPatches.push(patch)
      return HttpResponse.json({ ...task, estimateMinutes: patch.estimateMinutes ?? null, version: 2 })
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/tasks')

  // Under 'Tümü', open milestones are visible with their project chip and words progress.
  // The section renders while milestones are still loading, so wait for the item itself.
  const allMilestones = await screen.findByRole('region', { name: 'Kilometre taşları' })
  expect(await within(allMilestones).findByText('Taslak teslimi')).toBeVisible()
  expect(within(allMilestones).getByText('12 400 / 20 000 kelime')).toBeVisible()
  expect(within(allMilestones).getByText('Tez')).toBeVisible()

  // Selecting the project shows the word counts block with today's delta and chart.
  await visitor.click(screen.getByRole('button', { name: 'Tez' }))
  const wordsRegion = await screen.findByRole('region', { name: 'Kelime sayımı' })
  expect(within(wordsRegion).getByText('12 400 kelime')).toBeVisible()
  expect(within(wordsRegion).getByText('Bugün: +400 kelime (ilk ölçümden beri)')).toBeVisible()
  expect(within(wordsRegion).getByRole('img', { name: /Tez kelime sayımı grafiği/ })).toBeVisible()

  // Task estimate accepts hours like '1.5 sa' and saves 90 minutes.
  await visitor.click(screen.getByRole('button', { name: 'Bulgular yazımı' }))
  const sheet = within(screen.getByRole('dialog', { name: 'Görevi düzenle' }))
  await visitor.type(sheet.getByLabelText('Tahmini süre (dk / sa)'), '1.5 sa')
  expect(sheet.getByText('= 90 dk')).toBeVisible()
  await visitor.click(sheet.getByRole('button', { name: 'Kaydet' }))
  await waitFor(() => expect(taskPatches).toHaveLength(1))
  expect(taskPatches[0]).toMatchObject({ estimateMinutes: 90 })
})
