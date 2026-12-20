import { QueryClient } from '@tanstack/react-query'
import { act, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import { queryKeys } from '../api/queries'
import type { components } from '../api/types'
import { shiftCalendarDate } from '../lib/date'
import { apiUrl, defaultSettings, defaultTimerHandlers, tokens } from '../test/fixtures'
import { renderApp } from '../test/renderApp'

const fixture: components['schemas']['WeekResponse'] = {
  weekStart: '2026-12-14',
  focusedSeconds: 9000,
  goalSeconds: 28800,
  days: Array.from({ length: 7 }, (_, day) => ({
    date: shiftCalendarDate('2026-12-14', day),
    focusedSeconds: day === 0 ? 9000 : 0,
  })),
  byProject: [{ projectId: 'thesis', name: 'Tez', seconds: 9000 }],
  byTag: [{ tagId: 'writing', name: 'Yazım', seconds: 9000 }],
  tasksDone: [{ id: 'done', title: 'Tabloyu bitir', completedAt: '2026-12-14T14:00:00Z' }],
  waitingOn: [{ id: 'waiting', title: 'Bölüm 2', waitingOn: 'Danışman görüşü', followUpOn: '2026-12-21' }],
  resumeNotes: [{ taskId: 'resume', title: 'Bölüm 3', resumeNote: 'Tabloyu ekle', returnLink: 'https://example.com/thesis' }],
  wordCounts: [],
  markdown: '## Haftalık özet\n\n- **Tez**: 2,5 saat',
}

const requested: string[] = []
const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl('/weeks/:weekStart'), ({ params }) => {
    const weekStart = String(params.weekStart)
    requested.push(weekStart)
    return HttpResponse.json({
      ...fixture,
      weekStart,
      days: fixture.days.map((day, index) => ({ ...day, date: shiftCalendarDate(weekStart, index) })),
    })
  }),
  ...defaultTimerHandlers(),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  requested.length = 0
  vi.useRealTimers()
  vi.restoreAllMocks()
  server.resetHandlers()
})
afterAll(() => server.close())

test('should_render_summary_navigate_and_copy_server_markdown', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  // Still Sunday in UTC, but already the next week in the settings time zone.
  vi.setSystemTime(new Date('2026-12-13T22:00:00Z'))
  const visitor = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  const writeText = vi.spyOn(navigator.clipboard, 'writeText').mockResolvedValue(undefined)
  disposeApp = renderApp('/week')

  expect(await screen.findByText('2,5 / 8 sa')).toHaveClass('duration-num')
  const days = within(screen.getByRole('region', { name: 'Günler' }))
  expect(days.getAllByRole('listitem')).toHaveLength(7)
  expect(days.getByText('14 Aralık Pazartesi')).toBeVisible()
  expect(days.getByText('20 Aralık Pazar')).toBeVisible()
  expect(days.getByText('2 sa 30 dk')).toHaveClass('duration-num')
  expect(days.getAllByText('0 dk')).toHaveLength(6)
  expect(screen.getByText('Tez')).toBeVisible()
  expect(screen.getByText('Yazım')).toBeVisible()
  expect(screen.getByText('Tabloyu bitir')).toBeVisible()
  expect(screen.getByText('Danışman görüşü')).toBeVisible()
  expect(screen.getByText('Tabloyu ekle')).toBeVisible()
  expect(screen.getByRole('link', { name: 'Dönüş bağlantısı' })).toHaveAttribute('href', 'https://example.com/thesis')

  await visitor.click(screen.getByRole('button', { name: "Markdown'u kopyala" }))
  expect(await screen.findByText('Kopyalandı')).toBeVisible()
  expect(writeText).toHaveBeenCalledWith(fixture.markdown)

  await visitor.click(screen.getByRole('button', { name: 'Önceki' }))
  expect(await screen.findByText('7 Aralık Pazartesi')).toBeVisible()
  await visitor.click(screen.getByRole('button', { name: 'Sonraki' }))
  expect(await screen.findByText('14 Aralık Pazartesi')).toBeVisible()
  await visitor.click(screen.getByRole('button', { name: 'Sonraki' }))
  expect(await screen.findByText('21 Aralık Pazartesi')).toBeVisible()
  await visitor.click(screen.getByRole('button', { name: 'Bu hafta' }))
  expect(await screen.findByText('14 Aralık Pazartesi')).toBeVisible()
  expect(requested).toEqual(expect.arrayContaining(['2026-12-14', '2026-12-07', '2026-12-21']))
  expect(screen.queryByText('Kopyalandı')).toBeNull()
})

test('should_clear_clipboard_success_when_the_displayed_week_markdown_changes', async () => {
  const visitor = userEvent.setup()
  const queryClient = new QueryClient()
  let week = fixture
  server.use(http.get(apiUrl('/weeks/:weekStart'), ({ params }) =>
    HttpResponse.json({ ...week, weekStart: String(params.weekStart) }),
  ))
  disposeApp = renderApp('/week', queryClient)
  const copy = await screen.findByRole('button', { name: "Markdown'u kopyala" })
  await visitor.click(copy)
  expect(await screen.findByText('Kopyalandı')).toBeVisible()

  week = { ...week, focusedSeconds: 10800 }
  await act(() => queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks }))
  expect(await screen.findByText('3 / 8 sa')).toBeVisible()
  expect(screen.getByText('Kopyalandı')).toBeVisible()

  week = { ...week, focusedSeconds: 14400, markdown: '## Güncellenen özet' }
  await act(() => queryClient.invalidateQueries({ queryKey: queryKeys.allWeeks }))
  expect(await screen.findByText('4 / 8 sa')).toBeVisible()
  expect(screen.queryByText('Kopyalandı')).toBeNull()
  await visitor.click(copy)
  expect(await screen.findByText('Kopyalandı')).toBeVisible()
  expect(await navigator.clipboard.readText()).toBe('## Güncellenen özet')
})

test('should_show_done_task_estimates_and_estimate_accuracy_line', async () => {
  server.use(
    http.get(apiUrl('/weeks/:weekStart'), ({ params }) =>
      HttpResponse.json({
        ...fixture,
        weekStart: String(params.weekStart),
        tasksDone: [
          {
            id: 'done-1',
            title: 'Bölüm 3 analizi',
            completedAt: '2026-12-14T14:00:00Z',
            estimateMinutes: 60,
            focusedSeconds: 2100,
          },
          {
            id: 'done-2',
            title: 'Grafik çizimi',
            completedAt: '2026-12-15T14:00:00Z',
            estimateMinutes: 40,
            focusedSeconds: 6300,
          },
        ],
      }),
    ),
  )
  disposeApp = renderApp('/week')

  expect(await screen.findByText('Tahmin isabeti: 1,4 (%40 uzun sürdü)')).toBeVisible()
  expect(screen.getByText('35 dk / 1 sa')).toBeVisible()
  expect(screen.getByText('1 sa 45 dk / 40 dk')).toBeVisible()
})

test('should_renderWordCountsSectionOnWeekSummary', async () => {
  server.use(
    http.get(apiUrl('/weeks/:weekStart'), ({ params }) =>
      HttpResponse.json({
        ...fixture,
        weekStart: String(params.weekStart),
        wordCounts: [
          {
            projectId: 'thesis',
            name: 'Tez',
            latestWords: 12400,
            delta: 1240,
            fromFirst: false,
          },
          {
            projectId: 'paper',
            name: 'Makale',
            latestWords: 3200,
            delta: 500,
            fromFirst: true,
          },
        ],
      }),
    ),
  )

  disposeApp = renderApp('/week')
  const writingSection = await screen.findByRole('region', { name: 'Yazım' })
  expect(within(writingSection).getByText('Tez')).toBeVisible()
  expect(within(writingSection).getByText(/\+1 240 kelime/)).toBeVisible()
  expect(within(writingSection).getByText('Makale')).toBeVisible()
  expect(within(writingSection).getByText(/\+500 kelime \(ilk ölçümden beri\)/)).toBeVisible()
})
