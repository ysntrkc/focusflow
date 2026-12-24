import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test } from 'vitest'
import type { PutDayPlanRequest, Task, UpdateTaskRequest } from '../api/phase1'
import { todayInTimeZone } from '../lib/date'
import { apiUrl, defaultSettings, defaultTimerHandlers, makeProject, makeTask, tokens } from '../test/fixtures'
import { renderApp } from '../test/renderApp'

const today = todayInTimeZone(defaultSettings.timeZone)

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl('/projects'), () => HttpResponse.json([makeProject()])),
  http.get(apiUrl('/tags'), () => HttpResponse.json([{ id: 'tag-code', name: 'Kod', color: '#3D3A8C', version: 0 }])),
  ...defaultTimerHandlers(),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  server.resetHandlers()
})
afterAll(() => server.close())

test('shows inbox items oldest first and Bugüne ekle sets TODO and appends to day plan', async () => {
  const older = makeTask({
    id: 'inbox-older',
    title: 'Eski fikir',
    status: 'INBOX',
    version: 2,
    createdAt: '2026-12-13T08:00:00Z',
  })
  const newer = makeTask({
    id: 'inbox-newer',
    title: 'Yeni fikir',
    status: 'INBOX',
    version: 1,
    createdAt: '2026-12-14T12:00:00Z',
  })

  let inboxItems: Task[] = [newer, older]
  let planTaskIds = ['existing-today-task']
  let patchedStatus: UpdateTaskRequest | undefined
  let patchedIfMatch: string | null = null
  let putBody: PutDayPlanRequest | undefined

  server.use(
    http.get(apiUrl('/tasks'), () => HttpResponse.json(inboxItems)),
    http.get(apiUrl(`/day-plans/${today}`), () =>
      HttpResponse.json({ date: today, taskIds: planTaskIds }),
    ),
    http.patch(apiUrl('/tasks/inbox-older'), async ({ request }) => {
      patchedIfMatch = request.headers.get('If-Match')
      patchedStatus = await request.json() as UpdateTaskRequest
      inboxItems = inboxItems.filter((item) => item.id !== 'inbox-older')
      return HttpResponse.json({ ...older, status: 'TODO', version: 3 })
    }),
    http.put(apiUrl(`/day-plans/${today}`), async ({ request }) => {
      putBody = await request.json() as PutDayPlanRequest
      planTaskIds = putBody.taskIds
      return HttpResponse.json({ date: today, taskIds: planTaskIds })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/inbox')

  const listItems = await screen.findAllByRole('listitem')
  expect(listItems).toHaveLength(2)
  expect(listItems[0]).toHaveTextContent('Eski fikir')
  expect(listItems[1]).toHaveTextContent('Yeni fikir')

  const addButtons = screen.getAllByRole('button', { name: 'Bugüne ekle' })
  await visitor.click(addButtons[0]!)

  await waitFor(() => {
    expect(patchedIfMatch).toBe('2')
    expect(patchedStatus).toEqual({ status: 'TODO' })
    expect(putBody).toEqual({ taskIds: ['existing-today-task', 'inbox-older'] })
  })
  expect(screen.queryByText('Eski fikir')).toBeNull()
})

test('shows empty state when inbox is empty', async () => {
  server.use(
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    http.get(apiUrl(`/day-plans/${today}`), () => HttpResponse.json({ date: today, taskIds: [] })),
  )

  disposeApp = renderApp('/inbox')

  expect(await screen.findByText('Gelen kutusu boş')).toBeVisible()
})

test('aborts PUT when day-plan GET fails and lets the user retry without overwriting existing plan (#2)', async () => {
  const item = makeTask({
    id: 'inbox-item',
    title: 'Sunum slaytlarını gözden geçir',
    status: 'INBOX',
    version: 1,
  })
  let inboxItems: Task[] = [item]
  let failPlanRead = true
  let patchCount = 0
  const putBodies: PutDayPlanRequest[] = []

  server.use(
    http.get(apiUrl('/tasks'), () => HttpResponse.json(inboxItems)),
    http.get(apiUrl(`/day-plans/${today}`), () => {
      if (failPlanRead) {
        return HttpResponse.json({ detail: 'Sunucu geçici olarak yanıt vermiyor' }, { status: 500 })
      }
      return HttpResponse.json({ date: today, taskIds: ['existing-today-task'] })
    }),
    http.patch(apiUrl('/tasks/inbox-item'), () => {
      patchCount += 1
      inboxItems = []
      return HttpResponse.json({ ...item, status: 'TODO', version: 2 })
    }),
    http.put(apiUrl(`/day-plans/${today}`), async ({ request }) => {
      const body = await request.json() as PutDayPlanRequest
      putBodies.push(body)
      return HttpResponse.json({ date: today, taskIds: body.taskIds })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/inbox')

  expect(await screen.findByText('Sunum slaytlarını gözden geçir')).toBeVisible()
  await visitor.click(screen.getByRole('button', { name: 'Bugüne ekle' }))

  expect(await screen.findByRole('alert')).toHaveTextContent('Sunucu geçici olarak yanıt vermiyor')
  expect(putBodies).toHaveLength(0)
  expect(patchCount).toBe(0)

  failPlanRead = false
  await visitor.click(screen.getByRole('button', { name: 'Tekrar dene' }))

  await waitFor(() => {
    expect(putBodies).toEqual([{ taskIds: ['existing-today-task', 'inbox-item'] }])
  })
  expect(patchCount).toBe(1)
  expect(screen.queryByText('Sunum slaytlarını gözden geçir')).toBeNull()
})

test('should_show_project_and_tags_when_an_inbox_task_has_them', async () => {
  const labelled = makeTask({
    id: 'inbox-labelled',
    title: 'Şekli yenile',
    status: 'INBOX',
    projectId: makeProject().id,
    tagIds: ['tag-code'],
  })
  server.use(
    http.get(apiUrl('/tasks'), () => HttpResponse.json([labelled])),
    http.get(apiUrl(`/day-plans/${today}`), () => HttpResponse.json({ date: today, taskIds: [] })),
  )

  disposeApp = renderApp('/inbox')

  const labels = await screen.findByRole('list', { name: 'Proje ve etiketler' })
  await waitFor(() => expect(labels).toHaveTextContent('Yüksek lisans teziKod'))
})
