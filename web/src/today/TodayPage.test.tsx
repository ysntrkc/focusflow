import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import type { PutDayPlanRequest } from '../api/phase1'
import type { TimerCommand } from '../api/timer'
import { todayInTimeZone } from '../lib/date'
import {
  apiUrl,
  defaultSettings,
  defaultTimerHandlers,
  makeMilestone,
  makeMilestoneForecast,
  makeProject,
  makeRun,
  makeSession,
  makeTask,
  makeWeek,
  tokens,
} from '../test/fixtures'
import { renderApp } from '../test/renderApp'

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl('/weeks/:weekStart'), ({ params }) => HttpResponse.json(makeWeek(String(params.weekStart)))),
  ...defaultTimerHandlers(),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  vi.useRealTimers()
  vi.restoreAllMocks()
  server.resetHandlers()
})
afterAll(() => server.close())

test('should_open_completion_sheet_and_refresh_week_when_today_has_loaded_the_week', async () => {
  const session = makeSession({ resumeNote: 'Bir sonraki adım' })
  let focusedSeconds = 0
  let sendCompletion: (() => void) | undefined
  server.use(
    http.get(apiUrl('/day-plans/:date'), ({ params }) =>
      HttpResponse.json({ date: String(params.date), taskIds: [] }),
    ),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    http.get(apiUrl('/sessions'), () => HttpResponse.json([session])),
    http.get(apiUrl('/weeks/:weekStart'), ({ params }) =>
      HttpResponse.json(makeWeek(String(params.weekStart), { focusedSeconds, goalSeconds: 28800 })),
    ),
    http.get(apiUrl('/events'), () => new Response(new ReadableStream({
      start(controller) {
        sendCompletion = () => controller.enqueue(new TextEncoder().encode(
          `event: session-completed\ndata: ${JSON.stringify({ sessionId: session.id })}\n\n`,
        ))
      },
    }), { headers: { 'Content-Type': 'text/event-stream' } })),
  )

  disposeApp = renderApp('/')
  expect(await screen.findByText('0 dk / 8 sa')).toBeVisible()
  await waitFor(() => expect(sendCompletion).toBeDefined())

  focusedSeconds = 3600
  act(() => sendCompletion?.())

  const sheet = await screen.findByRole('dialog', { name: 'Nerede kaldın?' })
  await waitFor(() => expect(within(sheet).getByLabelText('Kaldığın yer')).toHaveValue('Bir sonraki adım'))
  expect(await screen.findByText('1 / 8 sa')).toBeInTheDocument()
})

test('shows the first not-done task as hero with resume note and Odaklan link', async () => {
  const today = todayInTimeZone(defaultSettings.timeZone)
  const doneTask = makeTask({
    id: 'task-done',
    title: 'Sabah okuması',
    status: 'DONE',
    completedAt: '2026-12-15T07:00:00Z',
  })
  const firstActive = makeTask({
    id: 'task-hero',
    title: 'Bölüm 3.2 bulguları',
    status: 'DOING',
    nextStep: 'Tablo 4 verilerini kontrol et',
    resumeNote: 'Sonuç paragrafının ikinci cümlesinde kaldım',
    returnLink: 'https://www.overleaf.com/project/thesis',
  })
  const secondActive = makeTask({
    id: 'task-second',
    title: 'Deney günlüklerini temizle',
    status: 'TODO',
  })

  server.use(
    http.get(apiUrl(`/day-plans/${today}`), () =>
      HttpResponse.json({ date: today, taskIds: [doneTask.id, firstActive.id, secondActive.id] }),
    ),
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      if (statuses.includes('DONE')) return HttpResponse.json([doneTask])
      return HttpResponse.json([firstActive, secondActive])
    }),
  )

  disposeApp = renderApp('/')

  expect(await screen.findByRole('heading', { name: firstActive.title })).toBeVisible()
  expect(screen.getByText('Tablo 4 verilerini kontrol et')).toBeVisible()
  expect(screen.getByText('Kaldığın yer')).toBeVisible()
  expect(screen.getByText('Sonuç paragrafının ikinci cümlesinde kaldım')).toBeVisible()

  const returnAnchor = screen.getByRole('link', { name: 'Aç' })
  expect(returnAnchor).toHaveAttribute('href', 'https://www.overleaf.com/project/thesis')
  expect(returnAnchor).toHaveAttribute('target', '_blank')

  const focusLink = screen.getByRole('link', { name: 'Odaklan' })
  expect(focusLink).toHaveAttribute('href', `/focus?task=${firstActive.id}`)

  expect(screen.getByText('Deney günlüklerini temizle')).toBeVisible()
  expect(screen.getByText('Sabah okuması')).toBeVisible()
})

test('shows the empty state with a link to tasks when today has no planned tasks', async () => {
  const today = todayInTimeZone(defaultSettings.timeZone)

  server.use(
    http.get(apiUrl(`/day-plans/${today}`), () =>
      HttpResponse.json({ date: today, taskIds: [] }),
    ),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
  )

  disposeApp = renderApp('/')

  expect(await screen.findByText('Bugün için görev seç')).toBeVisible()
  expect(screen.getByRole('link', { name: 'Görev seç' })).toHaveAttribute('href', '/tasks')
})

test('reorders and removes tasks from today with PUT /day-plans/{date}', async () => {
  const today = todayInTimeZone(defaultSettings.timeZone)
  const first = makeTask({ id: 'task-1', title: 'Birinci görev', status: 'TODO' })
  const second = makeTask({ id: 'task-2', title: 'İkinci görev', status: 'TODO' })
  let planIds = [first.id, second.id]
  const puts: PutDayPlanRequest[] = []

  server.use(
    http.get(apiUrl(`/day-plans/${today}`), () =>
      HttpResponse.json({ date: today, taskIds: planIds }),
    ),
    http.put(apiUrl(`/day-plans/${today}`), async ({ request }) => {
      const body = await request.json() as PutDayPlanRequest
      puts.push(body)
      planIds = body.taskIds
      return HttpResponse.json({ date: today, taskIds: planIds })
    }),
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      if (statuses.includes('DONE')) return HttpResponse.json([])
      return HttpResponse.json([first, second])
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/')

  expect(await screen.findByRole('heading', { name: 'Birinci görev' })).toBeVisible()
  await visitor.click(screen.getByRole('button', { name: 'İkinci görev yukarı taşı' }))

  await waitFor(() => {
    expect(puts[0]).toEqual({ taskIds: ['task-2', 'task-1'] })
    expect(screen.getByRole('heading', { name: 'İkinci görev' })).toBeVisible()
  })

  await visitor.click(screen.getByRole('button', { name: 'Birinci görev bugünden çıkar' }))

  await waitFor(() => {
    expect(puts[1]).toEqual({ taskIds: ['task-2'] })
    expect(screen.queryByText('Birinci görev')).toBeNull()
  })
})

test('preserves unresolved DONE task ids in day plan when reordering or removing while DONE query fails (#5)', async () => {
  const today = todayInTimeZone(defaultSettings.timeZone)
  const first = makeTask({ id: 'task-1', title: 'Aktif görev 1', status: 'TODO' })
  const second = makeTask({ id: 'task-2', title: 'Aktif görev 2', status: 'TODO' })
  let planIds = ['done-hidden-1', first.id, 'done-hidden-2', second.id]
  const puts: PutDayPlanRequest[] = []

  server.use(
    http.get(apiUrl(`/day-plans/${today}`), () =>
      HttpResponse.json({ date: today, taskIds: planIds }),
    ),
    http.put(apiUrl(`/day-plans/${today}`), async ({ request }) => {
      const body = await request.json() as PutDayPlanRequest
      puts.push(body)
      planIds = body.taskIds
      return HttpResponse.json({ date: today, taskIds: planIds })
    }),
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      if (statuses.includes('DONE')) {
        return HttpResponse.json({ detail: 'Tamamlananlar alınamadı' }, { status: 500 })
      }
      return HttpResponse.json([first, second])
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/')

  expect(await screen.findByRole('heading', { name: 'Aktif görev 1' })).toBeVisible()
  await visitor.click(screen.getByRole('button', { name: 'Aktif görev 2 yukarı taşı' }))

  await waitFor(() => {
    expect(puts[0]).toEqual({ taskIds: ['done-hidden-1', 'task-2', 'done-hidden-2', 'task-1'] })
  })

  await visitor.click(screen.getByRole('button', { name: 'Aktif görev 1 bugünden çıkar' }))

  await waitFor(() => {
    expect(puts[1]).toEqual({ taskIds: ['done-hidden-1', 'task-2', 'done-hidden-2'] })
  })
})

test('does not fall back to Istanbul day plan when settings fail on TodayPage (#9)', async () => {
  const planRequests: string[] = []

  server.use(
    http.get(apiUrl('/settings'), () =>
      HttpResponse.json({ detail: 'Ayarlar yüklenemedi' }, { status: 500 }),
    ),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    http.get(apiUrl('/day-plans/:date'), ({ params }) => {
      planRequests.push(String(params.date))
      return HttpResponse.json({ date: String(params.date), taskIds: [] })
    }),
  )

  disposeApp = renderApp('/')

  expect(await screen.findByRole('alert')).toHaveTextContent('Ayarlar yüklenemedi')
  expect(screen.getByRole('button', { name: 'Tekrar dene' })).toBeVisible()
  expect(planRequests).toEqual([])
})

test('rolls over today plan automatically at midnight in the configured time zone (#10)', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  // 2026-12-15 23:59:55 in Europe/Istanbul (UTC+3)
  vi.setSystemTime(new Date('2026-12-15T20:59:55.000Z'))

  const dec15Task = makeTask({ id: 'task-dec-15', title: '15 Aralık görevi', status: 'TODO' })
  const dec16Task = makeTask({ id: 'task-dec-16', title: '16 Aralık görevi', status: 'TODO' })

  server.use(
    http.get(apiUrl('/day-plans/2026-12-15'), () =>
      HttpResponse.json({ date: '2026-12-15', taskIds: [dec15Task.id] }),
    ),
    http.get(apiUrl('/day-plans/2026-12-16'), () =>
      HttpResponse.json({ date: '2026-12-16', taskIds: [dec16Task.id] }),
    ),
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      if (statuses.includes('DONE')) return HttpResponse.json([])
      return HttpResponse.json([dec15Task, dec16Task])
    }),
  )

  disposeApp = renderApp('/')

  await act(async () => {
    await Promise.resolve()
  })
  await waitFor(() => {
    expect(screen.getByRole('heading', { name: '15 Aralık görevi' })).toBeVisible()
  })
  expect(screen.getByText('15 Aralık Salı')).toBeVisible()

  await act(async () => {
    await vi.advanceTimersByTimeAsync(6_000)
  })

  await waitFor(() => {
    expect(screen.getByRole('heading', { name: '16 Aralık görevi' })).toBeVisible()
  })
  expect(screen.getByText('16 Aralık Çarşamba')).toBeVisible()
})

test('rechecks today date on visibilitychange after tab wakes on a new day (#10)', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T10:00:00.000Z'))

  const dec15Task = makeTask({ id: 'task-dec-15', title: 'Dünkü görev', status: 'TODO' })
  const dec16Task = makeTask({ id: 'task-dec-16', title: 'Yeni gün görevi', status: 'TODO' })

  server.use(
    http.get(apiUrl('/day-plans/2026-12-15'), () =>
      HttpResponse.json({ date: '2026-12-15', taskIds: [dec15Task.id] }),
    ),
    http.get(apiUrl('/day-plans/2026-12-16'), () =>
      HttpResponse.json({ date: '2026-12-16', taskIds: [dec16Task.id] }),
    ),
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      if (statuses.includes('DONE')) return HttpResponse.json([])
      return HttpResponse.json([dec15Task, dec16Task])
    }),
  )

  disposeApp = renderApp('/')

  await waitFor(() => {
    expect(screen.getByRole('heading', { name: 'Dünkü görev' })).toBeVisible()
  })

  // Simulate device sleep across midnight without firing the timer.
  vi.setSystemTime(new Date('2026-12-16T08:00:00.000Z'))
  Object.defineProperty(document, 'visibilityState', {
    configurable: true,
    value: 'visible',
  })

  await act(async () => {
    document.dispatchEvent(new Event('visibilitychange'))
    await Promise.resolve()
  })

  await waitFor(() => {
    expect(screen.getByRole('heading', { name: 'Yeni gün görevi' })).toBeVisible()
  })
  expect(screen.getByText('16 Aralık Çarşamba')).toBeVisible()
})

test('formats today heading on the exact calendar date for UTC+13 Pacific/Auckland without shifting a day (#11)', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  // 2026-12-15T05:00:00Z is 2026-12-15 18:00 in Pacific/Auckland (UTC+13 in December).
  // Noon UTC on 2026-12-15 formatted in Pacific/Auckland would wrongly shift to 16 Aralık Çarşamba.
  vi.setSystemTime(new Date('2026-12-15T05:00:00.000Z'))

  server.use(
    http.get(apiUrl('/settings'), () =>
      HttpResponse.json({ ...defaultSettings, timeZone: 'Pacific/Auckland' }),
    ),
    http.get(apiUrl('/day-plans/2026-12-15'), () =>
      HttpResponse.json({ date: '2026-12-15', taskIds: [] }),
    ),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
  )

  disposeApp = renderApp('/')

  await waitFor(() => {
    expect(screen.getByText('Bugün için görev seç')).toBeVisible()
  })
  expect(screen.getByText('15 Aralık Salı')).toBeVisible()
  expect(screen.queryByText('16 Aralık Çarşamba')).toBeNull()
})

test('hero button reads Odak sayfası and links to /focus without ?task= when timer is RUNNING or PAUSED (browser check C)', async () => {
  const today = todayInTimeZone(defaultSettings.timeZone)
  const hero = makeTask({
    id: 'task-hero-active',
    title: 'Tez giriş bölümü',
    status: 'DOING',
  })

  for (const status of ['RUNNING', 'PAUSED'] as const) {
    const activeSnapshot = status === 'RUNNING'
      ? {
          status: 'RUNNING' as const,
          phase: 'FOCUS' as const,
          version: 3,
          endsAt: new Date(Date.now() + 10 * 60 * 1000).toISOString(),
        }
      : {
          status: 'PAUSED' as const,
          phase: 'FOCUS' as const,
          version: 4,
          pausedRemainingSeconds: 600,
        }

    server.use(
      ...defaultTimerHandlers(activeSnapshot),
      http.get(apiUrl(`/day-plans/${today}`), () =>
        HttpResponse.json({ date: today, taskIds: [hero.id] }),
      ),
      http.get(apiUrl('/tasks'), ({ request }) => {
        const statuses = new URL(request.url).searchParams.getAll('status')
        if (statuses.includes('DONE')) return HttpResponse.json([])
        return HttpResponse.json([hero])
      }),
    )

    disposeApp = renderApp('/')

    const heading = await screen.findByRole('heading', { name: hero.title })
    const heroSection = heading.closest('section')!
    const focusLink = await waitFor(() => {
      const link = Array.from(heroSection.querySelectorAll('a')).find(
        (anchor) => anchor.textContent?.trim() === 'Odak sayfası',
      )
      expect(link).toBeTruthy()
      return link!
    })
    expect(focusLink).toHaveAttribute('href', '/focus')
    expect(heroSection.textContent).not.toContain('Odaklan')

    disposeApp()
    disposeApp = undefined
    server.resetHandlers()
  }
})

test('Today hero 5 dakika başla sends a 300s focus START for the hero task', async () => {
  const today = todayInTimeZone(defaultSettings.timeZone)
  const hero = makeTask({
    id: 'task-five-min',
    title: 'Deney düzeneği notu',
    status: 'TODO',
  })
  const commands: TimerCommand[] = []

  server.use(
    http.get(apiUrl(`/day-plans/${today}`), () =>
      HttpResponse.json({ date: today, taskIds: [hero.id] }),
    ),
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      if (statuses.includes('DONE')) return HttpResponse.json([])
      return HttpResponse.json([hero])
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
  disposeApp = renderApp('/')

  const fiveMinButton = await screen.findByRole('button', { name: '5 dakika başla' })
  await visitor.click(fiveMinButton)

  await waitFor(() => {
    expect(commands).toHaveLength(1)
  })
  expect(commands[0]?.type).toBe('START')
  expect(commands[0]?.phase).toBe('FOCUS')
  expect(commands[0]?.durationSeconds).toBe(300)
  expect(commands[0]?.taskId).toBe(hero.id)
})

test('should_show_due_waiting_tasks_and_hide_future_follow_ups_in_settings_time_zone', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-14T22:00:00Z'))
  const due = makeTask({
    id: 'due', title: 'Danışmandan geri bildirim', status: 'WAITING',
    waitingOn: 'İkinci bölümün değerlendirmesi', followUpOn: '2026-12-15',
  })
  const future = makeTask({
    id: 'future', title: 'Gelecek haftaki yanıt', status: 'WAITING', followUpOn: '2026-12-16',
  })
  const hero = makeTask({
    id: 'hero', title: 'Kaynak okumaları',
    checklist: [
      { id: '01940000-0000-7000-8000-000000000201', text: 'Özet', done: true },
      { id: '01940000-0000-7000-8000-000000000202', text: 'Yöntem', done: false },
    ],
  })
  server.use(
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      return HttpResponse.json([hero, due, future].filter((task) => statuses.includes(task.status)))
    }),
    http.get(apiUrl('/day-plans/2026-12-15'), () => HttpResponse.json({
      date: '2026-12-15', taskIds: [future.id, hero.id],
    })),
    http.get(apiUrl('/projects'), () => HttpResponse.json([])),
    http.get(apiUrl('/tags'), () => HttpResponse.json([])),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/')

  const followUps = await screen.findByRole('region', { name: 'Takip zamanı' })
  expect(followUps).toHaveTextContent(due.title)
  // The day plan can arrive after the tasks.
  expect(await screen.findByRole('heading', { name: hero.title })).toBeVisible()
  expect(screen.queryByText(future.title)).toBeNull()
  expect(screen.getByText('1/2')).toHaveClass('duration-num')
  await visitor.click(within(followUps).getByRole('button', { name: 'Takip ettim' }))
  expect(await screen.findByRole('dialog', { name: 'Görevi düzenle' })).toBeVisible()
  expect(screen.getByLabelText('Ne bekleniyor?')).toHaveValue(due.waitingOn)
})

test('should_show_today_milestone_line_with_badge_and_start_first_ready_task_on_tap', async () => {
  const today = todayInTimeZone(defaultSettings.timeZone)
  const p1 = makeProject({ id: '01940000-0000-7000-8000-000000000001', name: 'Tez' })
  const p2 = makeProject({ id: '01940000-0000-7000-8000-000000000002', name: 'Diğer' })
  const hero = makeTask({ id: 't-hero', projectId: p1.id, title: 'Ana görev', status: 'TODO' })
  const secondPlanned = makeTask({
    id: 't-second',
    projectId: p1.id,
    title: 'İkinci görev',
    status: 'TODO',
    focusedSeconds: 4800,
    estimateMinutes: 180,
  })
  const mNear = makeMilestone({
    id: 'm-near',
    projectId: p1.id,
    title: 'Bölüm 3',
    dueOn: '2026-12-20',
    forecast: makeMilestoneForecast({ status: 'BEHIND', daysLeft: 4, gapSeconds: -6 * 3600, partial: true }),
  })
  const mLaterBehind = makeMilestone({
    id: 'm-later',
    projectId: p1.id,
    title: 'Bölüm 4',
    dueOn: '2026-12-28',
    forecast: makeMilestoneForecast({ status: 'BEHIND', daysLeft: 12, gapSeconds: -7200 }),
  })
  const mOtherProject = makeMilestone({
    id: 'm-other',
    projectId: p2.id,
    title: 'Başka proje',
    dueOn: '2026-12-10',
    forecast: makeMilestoneForecast({ status: 'OVERDUE', daysLeft: -6, remainingSeconds: 3600 }),
  })
  const inboxLinked = makeTask({ id: 't-inbox', projectId: p1.id, milestoneId: mNear.id, status: 'INBOX', dueOn: '2026-12-10' })
  const waitingLinked = makeTask({ id: 't-wait', projectId: p1.id, milestoneId: mNear.id, status: 'WAITING', dueOn: '2026-12-10' })
  const todoLinked = makeTask({ id: 't-todo', projectId: p1.id, milestoneId: mNear.id, status: 'TODO', dueOn: '2026-12-17' })
  const doingLinked = makeTask({
    id: 't-doing',
    projectId: p1.id,
    milestoneId: mNear.id,
    status: 'DOING',
    focusMinutes: 40,
  })
  const commands: TimerCommand[] = []

  server.use(
    http.get(apiUrl(`/day-plans/${today}`), () => HttpResponse.json({ date: today, taskIds: [hero.id, secondPlanned.id] })),
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      const all = [hero, secondPlanned, inboxLinked, waitingLinked, todoLinked, doingLinked]
      return HttpResponse.json(all.filter((task) => statuses.includes(task.status)))
    }),
    http.get(apiUrl('/milestones'), () => HttpResponse.json([mOtherProject, mNear, mLaterBehind])),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      const body = await request.json() as TimerCommand
      commands.push(body)
      return HttpResponse.json({
        version: 2,
        status: 'RUNNING',
        phase: 'FOCUS',
        sessionId: 's-1',
        taskId: body.taskId ?? null,
        startedAt: new Date().toISOString(),
        endsAt: new Date(Date.now() + 2400_000).toISOString(),
        pausedRemainingSeconds: null,
        pausedRemainingMillis: null,
        focusedSeconds: 0,
        cycleIndex: 0,
        suggestedNextPhase: 'SHORT_BREAK',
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
  disposeApp = renderApp('/')

  expect(await screen.findByText('1 sa 20 dk / 3 sa')).toBeVisible()
  const region = await screen.findByRole('region', { name: 'Kilometre taşı' })
  expect(within(region).getByText('Bölüm 3 — 4 gün kaldı, 6 sa geride · tahmin eksik')).toBeVisible()
  expect(within(region).getByText('+1 geride')).toBeVisible()

  await visitor.click(within(region).getByRole('button'))
  await waitFor(() => expect(commands).toHaveLength(1))
  expect(commands[0]).toMatchObject({
    type: 'START',
    phase: 'FOCUS',
    durationSeconds: 40 * 60,
    taskId: doingLinked.id,
  })
})

test('should_fall_back_when_plan_is_empty_and_open_milestone_sheet_when_no_ready_task', async () => {
  const today = todayInTimeZone(defaultSettings.timeZone)
  const project = makeProject({ id: '01940000-0000-7000-8000-000000000001', name: 'Tez' })
  const milestone = makeMilestone({
    id: 'm-overdue',
    projectId: project.id,
    title: 'Tez teslimi',
    dueOn: '2026-12-12',
    forecast: makeMilestoneForecast({ status: 'OVERDUE', daysLeft: -3, remainingSeconds: 6 * 3600, linkedTasks: 0, openTasks: 0 }),
  })

  server.use(
    http.get(apiUrl(`/day-plans/${today}`), () => HttpResponse.json({ date: today, taskIds: [] })),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    http.get(apiUrl('/projects'), () => HttpResponse.json([project])),
    http.get(apiUrl('/tags'), () => HttpResponse.json([])),
    http.get(apiUrl('/milestones'), () => HttpResponse.json([milestone])),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/')

  const region = await screen.findByRole('region', { name: 'Kilometre taşı' })
  expect(within(region).getByText('Tez teslimi — 3 gün gecikti, 6 sa iş kaldı')).toBeVisible()

  await visitor.click(within(region).getByRole('button'))
  const dialog = await screen.findByRole('dialog', { name: 'Kilometre taşını düzenle' })
  expect(within(dialog).getByLabelText('Başlık')).toHaveValue('Tez teslimi')
})

test('should_open_milestone_sheet_instead_of_starting_focus_when_timer_is_running', async () => {
  const today = todayInTimeZone(defaultSettings.timeZone)
  const project = makeProject({ id: '01940000-0000-7000-8000-000000000001', name: 'Tez' })
  const milestone = makeMilestone({
    id: 'm-active',
    projectId: project.id,
    title: 'Bölüm 3',
    dueOn: '2026-12-20',
    forecast: makeMilestoneForecast({ status: 'ON_TRACK', daysLeft: 0 }),
  })
  const readyTask = makeTask({ id: 't-ready', projectId: project.id, milestoneId: milestone.id, status: 'TODO' })

  server.use(
    http.get(apiUrl(`/day-plans/${today}`), () => HttpResponse.json({ date: today, taskIds: [] })),
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      return HttpResponse.json(statuses.includes('TODO') ? [readyTask] : [])
    }),
    http.get(apiUrl('/projects'), () => HttpResponse.json([project])),
    http.get(apiUrl('/tags'), () => HttpResponse.json([])),
    http.get(apiUrl('/milestones'), () => HttpResponse.json([milestone])),
    ...defaultTimerHandlers({
      status: 'RUNNING',
      sessionId: 's-live',
      startedAt: new Date().toISOString(),
      endsAt: new Date(Date.now() + 1200_000).toISOString(),
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/')

  const region = await screen.findByRole('region', { name: 'Kilometre taşı' })
  expect(within(region).getByText('Bölüm 3 — bugün, yolunda')).toBeVisible()

  await visitor.click(within(region).getByRole('button'))
  const dialog = await screen.findByRole('dialog', { name: 'Kilometre taşını düzenle' })
  expect(within(dialog).getByLabelText('Başlık')).toHaveValue('Bölüm 3')
})

test('should_listRunningRunsOnTodayAndNotifyDedupedOnRunFinishedAndReconnect', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T09:12:00Z'))
  const today = todayInTimeZone(defaultSettings.timeZone)

  const notifications: { title: string; body?: string }[] = []
  class MockNotification {
    static permission: NotificationPermission = 'granted'
    constructor(title: string, options?: NotificationOptions) {
      notifications.push({ title, body: options?.body })
    }
  }
  vi.stubGlobal('Notification', MockNotification)

  const runningRun = makeRun({
    id: 'run-live',
    name: 'train-model',
    status: 'RUNNING',
    startedAt: '2026-12-15T06:00:00Z',
    finishedAt: null,
    host: 'gpu-1',
  })
  const caughtUpRun = makeRun({
    id: 'run-missed',
    name: 'dwt-ablation',
    status: 'SUCCEEDED',
    startedAt: '2026-12-15T07:00:00Z',
    finishedAt: '2026-12-15T09:00:00Z',
    metrics: { val_ssim: 0.74 },
  })

  let emitRunFinished: ((payload: unknown) => void) | undefined
  const finishedSinceCalls: string[] = []
  server.use(
    http.get(apiUrl(`/day-plans/${today}`), () => HttpResponse.json({ date: today, taskIds: [] })),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    http.get(apiUrl('/runs'), ({ request }) => {
      const url = new URL(request.url)
      if (url.searchParams.get('status') === 'RUNNING') {
        return HttpResponse.json([runningRun])
      }
      const finishedSince = url.searchParams.get('finishedSince')
      if (finishedSince) {
        finishedSinceCalls.push(finishedSince)
        return HttpResponse.json([caughtUpRun])
      }
      return HttpResponse.json([])
    }),
    http.get(apiUrl('/events'), () => new Response(new ReadableStream({
      start(controller) {
        emitRunFinished = (payload) => controller.enqueue(
          new TextEncoder().encode(`event: run-finished\ndata: ${JSON.stringify(payload)}\n\n`),
        )
      },
    }), { headers: { 'Content-Type': 'text/event-stream' } })),
  )

  disposeApp = renderApp('/')

  const runningSection = await screen.findByRole('region', { name: 'Çalışan deneyler' })
  expect(within(runningSection).getByText(/train-model/)).toBeVisible()
  expect(within(runningSection).getByText('3 sa 12 dk')).toBeVisible()
  expect(within(runningSection).getByText('gpu-1')).toBeVisible()

  // Reconnect catch-up queries finishedSince and notifies once for the unseen run.
  await waitFor(() => expect(finishedSinceCalls).toHaveLength(1))
  await waitFor(() => expect(notifications).toHaveLength(1))
  expect(notifications[0]?.body).toContain('dwt-ablation')

  // Duplicate SSE delivery for the same (runId, status) is deduped.
  await waitFor(() => expect(emitRunFinished).toBeDefined())
  act(() => {
    emitRunFinished?.({
      runId: caughtUpRun.id,
      name: caughtUpRun.name,
      status: 'SUCCEEDED',
      durationSeconds: 7200,
      metrics: { val_ssim: 0.74 },
    })
  })
  expect(notifications).toHaveLength(1)

  // New run-finished event notifies.
  act(() => {
    emitRunFinished?.({
      runId: 'run-new',
      name: 'her2-eval',
      status: 'FAILED',
      durationSeconds: 300,
      metrics: {},
    })
  })
  await waitFor(() => expect(notifications).toHaveLength(2))
  expect(notifications[1]).toEqual({
    title: 'Deney başarısız',
    body: 'Deney başarısız: her2-eval, 5 dk',
  })
})
