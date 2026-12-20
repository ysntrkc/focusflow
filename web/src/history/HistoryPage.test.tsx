import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import type { Run, UpdateRunRequest } from '../api/runs'
import type {
  CreateSessionRequest,
  ResolveSessionRequest,
  SessionResponse,
  UpdateSessionRequest,
} from '../api/timer'
import {
  apiUrl,
  defaultSettings,
  defaultTimerHandlers,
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

test('groups sessions by local day in the settings time zone and shows weekly goal bar numbers', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  // Tuesday 2026-12-15 12:00 UTC (15:00 in Europe/Istanbul, UTC+3).
  vi.setSystemTime(new Date('2026-12-15T12:00:00.000Z'))

  const taskWrite = makeTask({ id: 'task-write', title: 'Bölüm 3.2 yazımı' })
  const taskRead = makeTask({ id: 'task-read', title: 'Makale okuması' })

  // 2026-12-14T21:30:00Z is 2026-12-15 00:30 in Europe/Istanbul (UTC+3) -> Tuesday 15 Aralık Salı!
  const tuesdayLateUtc = makeSession({
    id: 'sess-tue',
    startedAt: '2026-12-14T21:30:00Z',
    endedAt: '2026-12-14T22:20:00Z',
    outcome: 'COMPLETED',
    focusedSeconds: 3000, // 50 dk
    resumeNote: 'Sonuç tablosunu güncelledim',
    segments: [
      { taskId: taskWrite.id, startedAt: '2026-12-14T21:30:00Z', endedAt: '2026-12-14T22:20:00Z' },
    ],
  })

  // 2026-12-14T18:00:00Z is 2026-12-14 21:00 in Europe/Istanbul -> Monday 14 Aralık Pazartesi!
  const mondayInterrupted = makeSession({
    id: 'sess-mon',
    startedAt: '2026-12-14T18:00:00Z',
    endedAt: '2026-12-14T18:40:00Z',
    outcome: 'INTERRUPTED',
    focusedSeconds: 2400, // 40 dk
    segments: [
      { taskId: taskRead.id, startedAt: '2026-12-14T18:00:00Z', endedAt: '2026-12-14T18:40:00Z' },
    ],
  })

  // Sunday 13 December is in the previous week and still appears in 14-day History.
  const prevWeekSession = makeSession({
    id: 'sess-prev',
    startedAt: '2026-12-13T10:00:00Z',
    endedAt: '2026-12-13T11:00:00Z',
    outcome: 'COMPLETED',
    focusedSeconds: 3600,
    segments: [{ taskId: null, startedAt: '2026-12-13T10:00:00Z', endedAt: '2026-12-13T11:00:00Z' }],
  })

  server.use(
    http.get(apiUrl('/settings'), () =>
      HttpResponse.json({ ...defaultSettings, timeZone: 'Europe/Istanbul', weeklyGoalHours: 10 }),
    ),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([taskWrite, taskRead])),
    http.get(apiUrl('/weeks/2026-12-14'), () => HttpResponse.json(
      makeWeek('2026-12-14', { focusedSeconds: 9000, goalSeconds: 28800 }),
    )),
    http.get(apiUrl('/sessions'), () =>
      HttpResponse.json([tuesdayLateUtc, mondayInterrupted, prevWeekSession]),
    ),
  )

  disposeApp = renderApp('/history')

  expect(await screen.findByRole('heading', { name: '15 Aralık Salı' })).toBeVisible()
  expect(screen.getByRole('heading', { name: '14 Aralık Pazartesi' })).toBeVisible()
  expect(screen.getByRole('heading', { name: '13 Aralık Pazar' })).toBeVisible()
  expect(within(screen.getByRole('main')).getByRole('link', { name: 'Haftalık özet' })).toHaveAttribute('href', '/week')
  expect(within(screen.getByRole('navigation', { name: 'Ana gezinme' })).getByRole('link', { name: 'Haftalık özet' })).toHaveAttribute('href', '/week')

  // The week endpoint supplies both the total and goal.
  expect(await screen.findByText('Bu hafta')).toBeVisible()
  expect(screen.getByText('2,5 / 8 sa')).toBeVisible()
  const progressbar = screen.getByRole('progressbar', { name: 'Haftalık odak hedefi' })
  expect(progressbar).toHaveAttribute('aria-valuenow', '2.5')
  expect(progressbar).toHaveAttribute('aria-valuemax', '8')

  // Verify day grouping and session fields (en dash without spaces, mono numerals).
  const tuesdaySection = screen.getByRole('heading', { name: '15 Aralık Salı' }).closest('section')!
  const tuesdayTimeRange = within(tuesdaySection).getByText('00:30–01:20')
  expect(tuesdayTimeRange).toBeVisible()
  expect(tuesdayTimeRange).toHaveClass('duration-num')
  expect(within(tuesdaySection).getByText('50 dk')).toBeVisible()
  expect(within(tuesdaySection).getByText('Bölüm 3.2 yazımı')).toBeVisible()
  expect(within(tuesdaySection).getByText('Sonuç tablosunu güncelledim')).toBeVisible()

  const mondaySection = screen.getByRole('heading', { name: '14 Aralık Pazartesi' }).closest('section')!
  expect(within(mondaySection).getByText('21:00–21:40')).toBeVisible()
  expect(within(mondaySection).getByText('40 dk')).toBeVisible()
  expect(within(mondaySection).getByText('Erken bitirildi')).toBeVisible()
  expect(within(mondaySection).getByText('Makale okuması')).toBeVisible()
})

test('WeeklyGoalBar displays minutes under one hour instead of 0 / 10 sa (browser check A & B)', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T12:00:00.000Z'))

  const shortSession = makeSession({
    id: 'sess-short',
    startedAt: '2026-12-15T02:10:00Z', // 05:10 in Europe/Istanbul
    endedAt: '2026-12-15T02:12:00Z', // 05:12 in Europe/Istanbul
    focusedSeconds: 120, // 2 dk
    segments: [{ taskId: null, startedAt: '2026-12-15T02:10:00Z', endedAt: '2026-12-15T02:12:00Z' }],
  })

  server.use(
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    http.get(apiUrl('/sessions'), () => HttpResponse.json([shortSession])),
    http.get(apiUrl('/weeks/2026-12-14'), () => HttpResponse.json(
      makeWeek('2026-12-14', { focusedSeconds: 120 }),
    )),
  )

  disposeApp = renderApp('/history')

  expect(await screen.findByText('2 dk / 10 sa')).toBeVisible()
  expect(screen.queryByText('0 / 10 sa')).toBeNull()
  expect(screen.getByText('05:10–05:12')).toBeVisible()
})

test('edits a session note/link with If-Match and deletes a session after confirmation', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T12:00:00.000Z'))

  let sessions: SessionResponse[] = [
    makeSession({
      id: 'sess-edit',
      version: 3,
      startedAt: '2026-12-15T08:00:00Z',
      endedAt: '2026-12-15T08:25:00Z',
      resumeNote: 'Eski not',
      returnLink: null,
      segments: [{ taskId: null, startedAt: '2026-12-15T08:00:00Z', endedAt: '2026-12-15T08:25:00Z' }],
    }),
  ]

  let patchIfMatch: string | null = null
  let patchBody: UpdateSessionRequest | undefined
  let deleteIfMatch: string | null = null

  server.use(
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    http.get(apiUrl('/sessions'), () => HttpResponse.json(sessions)),
    http.patch(apiUrl('/sessions/sess-edit'), async ({ request }) => {
      patchIfMatch = request.headers.get('If-Match')
      patchBody = await request.json() as UpdateSessionRequest
      sessions = [{
        ...sessions[0]!,
        resumeNote: patchBody.resumeNote ?? null,
        returnLink: patchBody.returnLink ?? null,
        version: 4,
      }]
      return HttpResponse.json(sessions[0])
    }),
    http.delete(apiUrl('/sessions/sess-edit'), ({ request }) => {
      deleteIfMatch = request.headers.get('If-Match')
      sessions = []
      return new HttpResponse(null, { status: 204 })
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/history')

  expect(await screen.findByText('Eski not')).toBeVisible()

  await visitor.click(screen.getByRole('button', { name: 'Düzenle' }))
  const sheet = await screen.findByRole('dialog', { name: 'Oturumu düzenle' })
  const noteInput = within(sheet).getByLabelText('Kaldığın yer')
  await visitor.clear(noteInput)
  await visitor.type(noteInput, 'Güncel not')
  await visitor.type(within(sheet).getByLabelText('Dönüş bağlantısı'), 'https://example.com/notes')
  await visitor.click(within(sheet).getByRole('button', { name: 'Kaydet' }))

  await waitFor(() => {
    expect(patchIfMatch).toBe('3')
    expect(patchBody).toEqual({
      resumeNote: 'Güncel not',
      returnLink: 'https://example.com/notes',
    })
    expect(screen.getByText('Güncel not')).toBeVisible()
  })

  await visitor.click(screen.getByRole('button', { name: 'Serbest odak oturumunu sil' }))
  const confirmDialog = await screen.findByRole('dialog', { name: 'Oturumu sil' })
  await visitor.click(within(confirmDialog).getByRole('button', { name: 'Silmeyi onayla' }))

  await waitFor(() => {
    expect(deleteIfMatch).toBe('4')
    expect(screen.getByText('Son 14 günde kayıtlı odak oturumu yok')).toBeVisible()
  })
})

test('Today page shows the same weekly goal line under Today hero', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T12:00:00.000Z'))

  const hero = makeTask({ id: 'task-hero', title: 'Önemli tez görevi', status: 'DOING' })
  server.use(
    http.get(apiUrl('/day-plans/2026-12-15'), () =>
      HttpResponse.json({ date: '2026-12-15', taskIds: [hero.id] }),
    ),
    http.get(apiUrl('/tasks'), ({ request }) => {
      const statuses = new URL(request.url).searchParams.getAll('status')
      if (statuses.includes('DONE')) return HttpResponse.json([])
      return HttpResponse.json([hero])
    }),
    http.get(apiUrl('/weeks/2026-12-14'), () => HttpResponse.json(
      makeWeek('2026-12-14', { focusedSeconds: 7200, goalSeconds: 28800 }),
    )),
  )

  disposeApp = renderApp('/')

  expect(await screen.findByRole('heading', { name: 'Önemli tez görevi' })).toBeVisible()
  expect(await screen.findByText('2 / 8 sa')).toBeVisible()
  expect(screen.getByRole('progressbar', { name: 'Haftalık odak hedefi' })).toBeVisible()
})

test('shows attendance cutoff on AUTO_COMPLETED session and trims with If-Match', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T12:00:00.000Z'))

  let sessions: SessionResponse[] = [
    makeSession({
      id: 'sess-auto',
      version: 5,
      outcome: 'AUTO_COMPLETED',
      startedAt: '2026-12-15T06:00:00Z', // 09:00 Europe/Istanbul
      endedAt: '2026-12-15T06:25:00Z',   // 09:25 Europe/Istanbul
      attendedUntil: '2026-12-15T06:12:00Z', // 09:12 Europe/Istanbul
      focusedSeconds: 1500,
      segments: [{ taskId: null, startedAt: '2026-12-15T06:00:00Z', endedAt: '2026-12-15T06:25:00Z' }],
    }),
  ]

  let trimIfMatch: string | null = null
  server.use(
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    http.get(apiUrl('/sessions'), () => HttpResponse.json(sessions)),
    http.post(apiUrl('/sessions/sess-auto/trim'), ({ request }) => {
      trimIfMatch = request.headers.get('If-Match')
      sessions = [
        {
          ...sessions[0]!,
          version: 6,
          endedAt: '2026-12-15T06:12:00Z',
          attendedUntil: null,
          focusedSeconds: 720,
          segments: [{ taskId: null, startedAt: '2026-12-15T06:00:00Z', endedAt: '2026-12-15T06:12:00Z' }],
        },
      ]
      return new HttpResponse(null, { status: 204 })
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/history')

  expect(await screen.findByText("Cihaz 09:12'den sonra sessizdi")).toBeVisible()
  await visitor.click(screen.getByRole('button', { name: 'Kırp' }))

  await waitFor(() => {
    expect(trimIfMatch).toBe('5')
    expect(screen.queryByText("Cihaz 09:12'den sonra sessizdi")).toBeNull()
    expect(screen.getByText('12 dk')).toBeVisible()
  })
})

test('excludes overlapping sessions from day and weekly totals, resolves with If-Match, and shows live overlap 409 message', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T12:00:00.000Z'))

  let sessions: SessionResponse[] = [
    makeSession({
      id: 'sess-counted',
      version: 1,
      startedAt: '2026-12-15T07:00:00Z',
      endedAt: '2026-12-15T07:30:00Z',
      focusedSeconds: 1800, // 30 dk
      overlaps: false,
      segments: [{ taskId: null, startedAt: '2026-12-15T07:00:00Z', endedAt: '2026-12-15T07:30:00Z' }],
    }),
    makeSession({
      id: 'sess-overlap',
      version: 3,
      startedAt: '2026-12-15T07:10:00Z',
      endedAt: '2026-12-15T07:45:00Z',
      focusedSeconds: 0,
      overlaps: true,
      source: 'OFFLINE',
      segments: [{ taskId: null, startedAt: '2026-12-15T07:10:00Z', endedAt: '2026-12-15T07:45:00Z' }],
    }),
  ]

  const resolveCalls: { ifMatch: string | null; body: ResolveSessionRequest }[] = []
  let rejectKeepLiveOnce = true

  server.use(
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    http.get(apiUrl('/sessions'), () => HttpResponse.json(sessions)),
    http.get(apiUrl('/weeks/2026-12-14'), () => HttpResponse.json(
      makeWeek('2026-12-14', { focusedSeconds: sessions[1]?.overlaps === false ? 2700 : 1800 }),
    )),
    http.post(apiUrl('/sessions/sess-overlap/resolve'), async ({ request }) => {
      const ifMatch = request.headers.get('If-Match')
      const body = await request.json() as ResolveSessionRequest
      resolveCalls.push({ ifMatch, body })

      if (body.action === 'KEEP' && rejectKeepLiveOnce) {
        rejectKeepLiveOnce = false
        return HttpResponse.json(
          { detail: 'Zamanlayıcı bitince tekrar dene' },
          { status: 409, headers: { 'Content-Type': 'application/problem+json' } },
        )
      }

      if (body.action === 'KEEP') {
        sessions = [
          sessions[0]!,
          {
            ...sessions[1]!,
            version: 4,
            overlaps: false,
            focusedSeconds: 900, // 15 dk remaining after subtraction
          },
        ]
      } else {
        sessions = [sessions[0]!]
      }
      return new HttpResponse(null, { status: 204 })
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/history')

  expect(await screen.findByText('Çakışıyor — toplama girmiyor')).toBeVisible()
  // Weekly bar and day total count ONLY the 30 dk non-overlapping session.
  expect(await screen.findByText('30 dk / 10 sa')).toBeVisible()
  expect(screen.getByText('Toplam 30 dk')).toBeVisible()

  // First Tut returns 409 because live timer overlaps.
  await visitor.click(screen.getByRole('button', { name: 'Tut' }))
  expect(await screen.findByRole('status')).toHaveTextContent('Zamanlayıcı bitince tekrar dene')
  expect(resolveCalls[0]).toEqual({ ifMatch: '3', body: { action: 'KEEP' } })

  // Second Tut succeeds and updates totals to 45 dk.
  await visitor.click(screen.getByRole('button', { name: 'Tut' }))
  await waitFor(() => {
    expect(screen.queryByText('Çakışıyor — toplama girmiyor')).toBeNull()
    expect(screen.getByText('45 dk / 10 sa')).toBeVisible()
    expect(screen.getByText('Toplam 45 dk')).toBeVisible()
  })
})

test('manual session sheet converts entered times in the settings time zone and sends a UUIDv7 id', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T18:00:00.000Z'))

  const UUIDV7_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/
  const task = makeTask({ id: '01940000-0000-7000-8000-000000000101', title: 'Bölüm 2 analizi' })

  let createdRequest: CreateSessionRequest | undefined
  let sessions: SessionResponse[] = []

  server.use(
    // America/New_York is UTC-5 in December.
    http.get(apiUrl('/settings'), () =>
      HttpResponse.json({ ...defaultSettings, timeZone: 'America/New_York' }),
    ),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([task])),
    http.get(apiUrl('/sessions'), () => HttpResponse.json(sessions)),
    http.post(apiUrl('/sessions'), async ({ request }) => {
      createdRequest = await request.json() as CreateSessionRequest
      const created = makeSession({
        id: createdRequest.id,
        startedAt: createdRequest.startedAt,
        endedAt: createdRequest.endedAt,
        resumeNote: createdRequest.resumeNote ?? null,
        segments: createdRequest.segments,
        focusedSeconds: 2700,
        source: 'MANUAL',
      })
      sessions = [created]
      return HttpResponse.json(created, { status: 201 })
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/history')

  await visitor.click(await screen.findByRole('button', { name: 'Oturum ekle' }))
  const sheet = await screen.findByRole('dialog', { name: 'Oturum ekle' })

  const dateInput = within(sheet).getByLabelText('Tarih')
  expect(dateInput).toHaveValue('2026-12-15')

  await visitor.type(within(sheet).getByLabelText('Başlangıç'), '09:15')
  await visitor.type(within(sheet).getByLabelText('Bitiş'), '10:00')
  await visitor.selectOptions(within(sheet).getByLabelText('Görev'), task.id)
  await visitor.type(within(sheet).getByLabelText('Not'), 'Elle eklendi')
  await visitor.click(within(sheet).getByRole('button', { name: 'Kaydet' }))

  await waitFor(() => {
    expect(createdRequest).toBeDefined()
  })

  expect(createdRequest?.id).toMatch(UUIDV7_PATTERN)
  // 09:15–10:00 America/New_York (UTC-5) == 14:15Z–15:00Z!
  expect(createdRequest?.startedAt).toBe('2026-12-15T14:15:00Z')
  expect(createdRequest?.endedAt).toBe('2026-12-15T15:00:00Z')
  expect(createdRequest?.segments).toEqual([
    {
      taskId: task.id,
      startedAt: '2026-12-15T14:15:00Z',
      endedAt: '2026-12-15T15:00:00Z',
    },
  ])
  expect(createdRequest?.resumeNote).toBe('Elle eklendi')
})

test('manual session sheet rejects nonexistent and ambiguous DST wall-clock times (#10)', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-03-08T15:00:00.000Z'))

  let postCount = 0
  server.use(
    http.get(apiUrl('/settings'), () =>
      HttpResponse.json({ ...defaultSettings, timeZone: 'America/New_York' }),
    ),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    http.get(apiUrl('/sessions'), () => HttpResponse.json([])),
    http.post(apiUrl('/sessions'), () => {
      postCount += 1
      return HttpResponse.json(makeSession(), { status: 201 })
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/history')

  await visitor.click(await screen.findByRole('button', { name: 'Oturum ekle' }))
  const sheet = await screen.findByRole('dialog', { name: 'Oturum ekle' })

  // Spring-forward nonexistent time: 2026-03-08 02:30 in America/New_York.
  await visitor.type(within(sheet).getByLabelText('Başlangıç'), '02:30')
  await visitor.type(within(sheet).getByLabelText('Bitiş'), '03:30')
  await visitor.click(within(sheet).getByRole('button', { name: 'Kaydet' }))

  expect(await within(sheet).findByRole('alert')).toHaveTextContent(
    'Bu saat bu tarihte yok (saat değişimi)',
  )
  expect(postCount).toBe(0)

  // Fall-back ambiguous time: 2026-11-01 01:30 in America/New_York.
  const dateInput = within(sheet).getByLabelText('Tarih')
  const startInput = within(sheet).getByLabelText('Başlangıç')
  const endInput = within(sheet).getByLabelText('Bitiş')
  await visitor.clear(dateInput)
  await visitor.type(dateInput, '2026-11-01')
  await visitor.clear(startInput)
  await visitor.type(startInput, '01:30')
  await visitor.clear(endInput)
  await visitor.type(endInput, '02:30')
  await visitor.click(within(sheet).getByRole('button', { name: 'Kaydet' }))

  expect(await within(sheet).findByRole('alert')).toHaveTextContent(
    'Bu saat bu tarihte yok (saat değişimi)',
  )
  expect(postCount).toBe(0)
})

test('should_showRunsOnDayTimelineWithoutCountingAsFocusAndAllowEditAndDelete', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T12:00:00.000Z'))

  const project = makeProject({ id: '01940000-0000-7000-8000-000000000001', name: 'Tez' })
  const session = makeSession({
    id: 'sess-day',
    startedAt: '2026-12-15T07:00:00Z',
    endedAt: '2026-12-15T07:50:00Z',
    focusedSeconds: 3000,
  })
  let runs: Run[] = [
    makeRun({
      id: 'run-lost',
      name: 'train-model',
      status: 'LOST',
      startedAt: '2026-12-15T05:00:00Z',
      finishedAt: '2026-12-15T08:00:00Z',
      projectId: project.id,
      host: 'gpu-1',
      metrics: { val_ssim: 0.71 },
      version: 2,
    }),
  ]
  const patchBodies: UpdateRunRequest[] = []
  let deletedId: string | null = null

  server.use(
    http.get(apiUrl('/projects'), () => HttpResponse.json([project])),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    http.get(apiUrl('/sessions'), () => HttpResponse.json([session])),
    http.get(apiUrl('/runs'), () => HttpResponse.json(runs)),
    http.patch(apiUrl('/runs/:id'), async ({ params, request }) => {
      const body = await request.json() as UpdateRunRequest
      patchBodies.push(body)
      runs = runs.map((item) =>
        item.id === String(params.id)
          ? { ...item, status: body.status ?? item.status, note: body.note ?? item.note, version: item.version + 1 }
          : item,
      )
      return HttpResponse.json(runs.find((item) => item.id === String(params.id)))
    }),
    http.delete(apiUrl('/runs/:id'), ({ params }) => {
      deletedId = String(params.id)
      runs = runs.filter((item) => item.id !== deletedId)
      return new HttpResponse(null, { status: 204 })
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/history')

  const daySection = (await screen.findByRole('heading', { name: '15 Aralık Salı' })).closest('section')!
  // Daily focus total reflects only the 50 dk session, NOT the 3h run.
  expect(within(daySection).getByText('Toplam 50 dk')).toBeVisible()
  expect(within(daySection).getByLabelText('Gün zaman çizelgesi')).toBeVisible()
  expect(within(daySection).getByText('train-model')).toBeVisible()
  expect(within(daySection).getByText('val_ssim: 0,71')).toBeVisible()

  // Edit sheet can mark a LOST run FAILED.
  await visitor.click(within(daySection).getByRole('button', { name: 'train-model koşusunu düzenle' }))
  const sheet = await screen.findByRole('dialog', { name: 'Deney koşusunu düzenle' })
  await visitor.click(within(sheet).getByRole('button', { name: 'Başarısız işaretle' }))
  await waitFor(() => expect(patchBodies).toEqual([{ status: 'FAILED' }]))
  expect(await within(daySection).findByText('Başarısız')).toBeVisible()

  // Delete run.
  await visitor.click(within(daySection).getByRole('button', { name: 'train-model koşusunu sil' }))
  const deleteDialog = await screen.findByRole('dialog', { name: 'Deney koşusunu sil' })
  await visitor.click(within(deleteDialog).getByRole('button', { name: 'Silmeyi onayla' }))
  await waitFor(() => expect(deletedId).toBe('run-lost'))
  await waitFor(() => expect(within(daySection).queryByText('train-model')).toBeNull())
})

test('marks flow sessions, shows flow cap text, rating, distractions, and edits them in SessionEditSheet', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.setSystemTime(new Date('2026-12-15T12:00:00.000Z'))

  // 02:12 UTC = 05:12 in Europe/Istanbul (UTC+3).
  let sessions: SessionResponse[] = [
    makeSession({
      id: 'sess-flow-cap',
      mode: 'FLOW',
      outcome: 'AUTO_COMPLETED',
      attendedUntil: '2026-12-15T02:12:00Z',
      startedAt: '2026-12-15T02:00:00Z',
      endedAt: '2026-12-15T05:00:00Z',
      focusedSeconds: 10_800,
      rating: 4,
      distractions: 2,
      version: 1,
      segments: [
        { taskId: null, startedAt: '2026-12-15T02:00:00Z', endedAt: '2026-12-15T05:00:00Z' },
      ],
    }),
  ]
  let patchBody: UpdateSessionRequest | undefined

  server.use(
    http.get(apiUrl('/projects'), () => HttpResponse.json([])),
    http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
    http.get(apiUrl('/runs'), () => HttpResponse.json([])),
    http.get(apiUrl('/sessions'), () => HttpResponse.json(sessions)),
    http.patch(apiUrl('/sessions/:id'), async ({ request }) => {
      patchBody = await request.json() as UpdateSessionRequest
      sessions = sessions.map((s) => ({
        ...s,
        rating: patchBody?.rating !== undefined ? patchBody.rating : s.rating,
        distractions: patchBody?.distractions !== undefined ? patchBody.distractions : s.distractions,
        version: s.version + 1,
      }))
      return HttpResponse.json(sessions[0])
    }),
  )

  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  disposeApp = renderApp('/history')

  const daySection = (await screen.findByRole('heading', { name: '15 Aralık Salı' })).closest('section')!
  expect(within(daySection).getByText('Akış')).toBeVisible()
  expect(within(daySection).getByText('Odak 4/5')).toBeVisible()
  expect(within(daySection).getByText('2 dağılma')).toBeVisible()
  expect(within(daySection).getByText('Akış 3 saat sınırında durdu; son işlem 05:12')).toBeVisible()
  expect(within(daySection).queryByText(/Cihaz.*sessizdi/)).toBeNull()

  await visitor.click(within(daySection).getByRole('button', { name: 'Düzenle' }))
  const editSheet = await screen.findByRole('dialog', { name: 'Oturumu düzenle' })
  const ratingGroup = within(editSheet).getByRole('group', { name: 'Odak nasıldı?' })
  await visitor.click(within(ratingGroup).getByRole('button', { name: '5' }))
  const distInput = within(editSheet).getByLabelText('Dağılma sayısı')
  await visitor.clear(distInput)
  await visitor.type(distInput, '1')
  await visitor.click(within(editSheet).getByRole('button', { name: 'Kaydet' }))

  await waitFor(() => {
    expect(patchBody?.rating).toBe(5)
    expect(patchBody?.distractions).toBe(1)
  })
  expect(await within(daySection).findByText('Odak 5/5')).toBeVisible()
  expect(within(daySection).getByText('1 dağılma')).toBeVisible()
})

