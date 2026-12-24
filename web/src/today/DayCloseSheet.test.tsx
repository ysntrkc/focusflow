import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, beforeEach, expect, test } from 'vitest'
import type { Task } from '../api/phase1'
import { shiftCalendarDate, todayInTimeZone } from '../lib/date'
import {
  apiUrl,
  defaultSettings,
  defaultTimerHandlers,
  makeTask,
  makeWeek,
  tokens,
} from '../test/fixtures'
import { renderApp } from '../test/renderApp'

const today = todayInTimeZone(defaultSettings.timeZone)
const tomorrow = shiftCalendarDate(today, 1)

let plans: Record<string, string[]>
let tasks: Task[]
let planPuts: { date: string; taskIds: string[] }[]
let taskPatches: { id: string; version: string | null; body: Partial<Task> }[]

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl('/projects'), () => HttpResponse.json([])),
  http.get(apiUrl('/weeks/:weekStart'), ({ params }) => {
    const week = makeWeek(String(params.weekStart))
    return HttpResponse.json({
      ...week,
      days: week.days.map((day) => (day.date === today ? { ...day, focusedSeconds: 5100 } : day)),
    })
  }),
  http.get(apiUrl('/day-plans/:date'), ({ params }) =>
    HttpResponse.json({ date: params.date, taskIds: plans[String(params.date)] ?? [] })),
  http.put(apiUrl('/day-plans/:date'), async ({ params, request }) => {
    const date = String(params.date)
    const { taskIds } = await request.json() as { taskIds: string[] }
    planPuts.push({ date, taskIds })
    plans[date] = taskIds
    return HttpResponse.json({ date, taskIds })
  }),
  http.get(apiUrl('/tasks'), ({ request }) => {
    const statuses = new URL(request.url).searchParams.getAll('status')
    return HttpResponse.json(tasks.filter((task) => statuses.includes(task.status)))
  }),
  http.patch(apiUrl('/tasks/:id'), async ({ params, request }) => {
    const id = String(params.id)
    const version = request.headers.get('If-Match')
    const body = await request.json() as Partial<Task>
    taskPatches.push({ id, version, body })
    const task = tasks.find((item) => item.id === id)!
    if (String(task.version) !== version) {
      return HttpResponse.json({ title: 'Conflict', status: 409 }, { status: 409 })
    }
    const saved = {
      ...task,
      ...body,
      completedAt: body.status === 'DONE' ? new Date().toISOString() : task.completedAt,
      version: task.version + 1,
    }
    tasks = tasks.map((item) => (item.id === id ? saved : item))
    return HttpResponse.json(saved)
  }),
  ...defaultTimerHandlers(),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
beforeEach(() => {
  localStorage.removeItem('focusflow.dayReview')
  planPuts = []
  taskPatches = []
  tasks = [
    makeTask({ id: 'done', title: 'Biten iş', status: 'DONE', completedAt: new Date().toISOString() }),
    makeTask({ id: 'old', title: 'Eski iş', status: 'DONE', completedAt: new Date(Date.now() - 3 * 86_400_000).toISOString() }),
    makeTask({ id: 'a', title: 'Birinci', resumeNote: 'Eski not' }),
    makeTask({ id: 'b', title: 'İkinci' }),
    makeTask({ id: 'waiting', title: 'Bekleyen', status: 'WAITING' }),
  ]
  plans = { [today]: ['done', 'a', 'b', 'waiting'] }
})
afterEach(() => {
  disposeApp?.()
  server.resetHandlers()
})
afterAll(() => server.close())

async function openReview() {
  const visitor = userEvent.setup()
  disposeApp = renderApp('/')
  await visitor.click(await screen.findByRole('link', { name: 'Günü kapat' }))
  const sheet = await screen.findByRole('dialog', { name: 'Günü kapat' })
  await within(sheet).findByRole('heading', { name: 'Yarım kalanlar' })
  return { visitor, sheet: within(sheet) }
}

test('should_show_the_day_when_the_review_opens', async () => {
  const { sheet } = await openReview()

  expect(await sheet.findByText('1 sa 25 dk odak')).toBeInTheDocument()
  expect(sheet.getByText('Biten iş')).toBeInTheDocument()
  expect(sheet.queryByText('Eski iş')).not.toBeInTheDocument()
  expect(sheet.queryByText('Bekleyen')).not.toBeInTheDocument()
  expect(sheet.getAllByLabelText('Kaldığın yer')[0]).toHaveValue('Eski not')
})

test('should_plan_tomorrow_and_save_changed_notes_when_the_day_is_closed', async () => {
  plans[tomorrow] = ['later']
  const { visitor, sheet } = await openReview()

  await visitor.click(sheet.getByRole('switch', { name: 'İkinci yarına taşı' }))
  const note = sheet.getAllByLabelText('Kaldığın yer')[0]!
  await visitor.clear(note)
  await visitor.type(note, 'Tablo 4')
  await visitor.click(sheet.getByRole('button', { name: 'Günü kapat' }))

  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
  expect(planPuts).toEqual([{ date: tomorrow, taskIds: ['later', 'a'] }])
  expect(taskPatches).toEqual([{ id: 'a', version: '1', body: { resumeNote: 'Tablo 4' } }])
  expect(await screen.findByText('Gün kapandı. Yarına 1 görev eklendi.')).toBeInTheDocument()
  expect(window.location.search).toBe('')
})

test('should_keep_earlier_choices_when_the_review_is_reopened', async () => {
  plans[tomorrow] = ['b']
  const { visitor, sheet } = await openReview()

  expect(sheet.getByRole('switch', { name: 'Birinci yarına taşı' })).not.toBeChecked()
  const second = sheet.getByRole('switch', { name: 'İkinci yarına taşı' })
  expect(second).toBeChecked()
  await visitor.click(second)
  await visitor.click(sheet.getByRole('button', { name: 'Günü kapat' }))

  await waitFor(() => expect(planPuts).toEqual([{ date: tomorrow, taskIds: [] }]))
})

test('should_not_move_a_task_when_it_is_finished_in_the_review', async () => {
  plans[tomorrow] = ['a', 'b']
  const { visitor, sheet } = await openReview()

  await visitor.click(sheet.getByRole('checkbox', { name: 'Birinci tamamlandı' }))
  await waitFor(() => expect(sheet.getByRole('checkbox', { name: 'Birinci tamamlandı' })).toBeChecked())
  const submit = sheet.getByRole('button', { name: 'Günü kapat' })
  await waitFor(() => expect(submit).toBeEnabled())
  await visitor.click(submit)

  await waitFor(() => expect(planPuts).toEqual([{ date: tomorrow, taskIds: ['b'] }]))
})

test('should_keep_the_draft_and_show_the_other_note_when_the_task_changed_elsewhere', async () => {
  const { visitor, sheet } = await openReview()
  const note = sheet.getAllByLabelText('Kaldığın yer')[0]!
  await visitor.clear(note)
  await visitor.type(note, 'Benim notum')
  tasks = tasks.map((task) => (task.id === 'a' ? { ...task, resumeNote: 'Telefondan', version: 2 } : task))
  await visitor.click(sheet.getByRole('button', { name: 'Günü kapat' }))

  expect(await sheet.findByRole('alert')).toHaveTextContent('başka yerde değişti')
  expect(sheet.getByText(/“Telefondan”/)).toBeInTheDocument()
  expect(note).toHaveValue('Benim notum')
  expect(planPuts).toEqual([])

  await visitor.click(sheet.getByRole('button', { name: 'Günü kapat' }))
  await waitFor(() => expect(planPuts).toEqual([{ date: tomorrow, taskIds: ['a', 'b'] }]))
  expect(taskPatches.at(-1)).toEqual({ id: 'a', version: '2', body: { resumeNote: 'Benim notum' } })
})

test('should_retry_only_the_plan_when_the_plan_could_not_be_saved', async () => {
  server.use(http.put(apiUrl('/day-plans/:date'), () => HttpResponse.error(), { once: true }))
  const { visitor, sheet } = await openReview()
  await visitor.type(sheet.getAllByLabelText('Kaldığın yer')[1]!, 'Giriş')
  await visitor.click(sheet.getByRole('button', { name: 'Günü kapat' }))

  expect(await sheet.findByRole('alert')).toBeInTheDocument()
  await visitor.click(sheet.getByRole('button', { name: 'Günü kapat' }))

  await waitFor(() => expect(planPuts).toEqual([{ date: tomorrow, taskIds: ['a', 'b'] }]))
  expect(taskPatches).toHaveLength(1)
})

test('should_keep_every_task_off_when_the_reopened_review_had_moved_none', async () => {
  const { visitor, sheet } = await openReview()
  await visitor.click(sheet.getByRole('switch', { name: 'Birinci yarına taşı' }))
  await visitor.click(sheet.getByRole('switch', { name: 'İkinci yarına taşı' }))
  await visitor.click(sheet.getByRole('button', { name: 'Günü kapat' }))
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())

  await visitor.click(screen.getByRole('link', { name: 'Günü kapat' }))
  expect(await screen.findByRole('switch', { name: 'Birinci yarına taşı' })).not.toBeChecked()
  expect(screen.getByRole('switch', { name: 'İkinci yarına taşı' })).not.toBeChecked()
  expect(planPuts).toEqual([])
})

test('should_drop_a_planned_task_from_tomorrow_when_it_was_finished_after_midnight', async () => {
  plans[tomorrow] = ['done', 'a', 'b']
  tasks = tasks.map((task) => (
    task.id === 'done' ? { ...task, completedAt: new Date(Date.now() + 86_400_000).toISOString() } : task
  ))
  const { visitor, sheet } = await openReview()

  expect(sheet.getByText('Biten iş')).toBeInTheDocument()
  await visitor.click(sheet.getByRole('button', { name: 'Günü kapat' }))

  await waitFor(() => expect(planPuts).toEqual([{ date: tomorrow, taskIds: ['a', 'b'] }]))
})
