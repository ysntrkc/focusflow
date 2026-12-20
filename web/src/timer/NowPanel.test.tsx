import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test } from 'vitest'
import { todayInTimeZone } from '../lib/date'
import { NOW_PANEL_EVERYWHERE_KEY, nowPanelVisible } from '../shell/nowPanelPreference'
import {
  apiUrl,
  createIdleEventsResponse,
  defaultSettings,
  makeTask,
  makeTimerSnapshot,
  makeWeek,
  tokens,
} from '../test/fixtures'
import { renderApp } from '../test/renderApp'
import { phaseTone } from './phaseTone'
import { phaseProgress } from './progress'

const today = todayInTimeZone(defaultSettings.timeZone)
const task = makeTask({ id: 'task-now', title: 'Bölüm 3 yöntem taslağı' })
const running = makeTimerSnapshot({
  version: 3,
  status: 'RUNNING',
  phase: 'FOCUS',
  taskId: task.id,
  segmentStartedAt: new Date(Date.now() - 32 * 60 * 1000).toISOString(),
  endsAt: new Date(Date.now() + 18 * 60 * 1000).toISOString(),
})

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl(`/day-plans/${today}`), () => HttpResponse.json({ date: today, taskIds: [] })),
  http.get(apiUrl('/sessions'), () => HttpResponse.json([])),
  http.get(apiUrl('/tags'), () => HttpResponse.json([])),
  http.get(apiUrl('/tasks'), () => HttpResponse.json([task])),
  http.get(apiUrl('/timer'), () => HttpResponse.json(running)),
  http.get(apiUrl('/events'), () => createIdleEventsResponse(running)),
  http.get(apiUrl('/weeks/:weekStart'), ({ params }) =>
    HttpResponse.json(makeWeek(String(params.weekStart), {
      focusedSeconds: 2 * 3600,
      goalSeconds: 8 * 3600,
      days: [{ date: today, focusedSeconds: 80 * 60 }],
    }))),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  window.localStorage.removeItem(NOW_PANEL_EVERYWHERE_KEY)
  server.resetHandlers()
})
afterAll(() => server.close())

test('should_colour_focus_hema_flow_eosin_and_breaks_sage', () => {
  expect(phaseTone('FOCUS', 'TIMED')).toBe('hema')
  expect(phaseTone('FOCUS', 'FLOW')).toBe('eosin')
  expect(phaseTone('SHORT_BREAK', 'TIMED')).toBe('sage')
  expect(phaseTone('LONG_BREAK', 'FLOW')).toBe('sage')
})

test('should_measure_progress_against_the_real_phase_length_not_the_default', () => {
  const now = Date.now()
  const fiftyMinuteTask = makeTimerSnapshot({
    status: 'RUNNING',
    phase: 'FOCUS',
    mode: 'TIMED',
    segmentStartedAt: new Date(now - 10 * 60 * 1000).toISOString(),
    endsAt: new Date(now + 40 * 60 * 1000).toISOString(),
  })
  const progress = phaseProgress(fiftyMinuteTask, 40 * 60, 25 * 60)
  expect(Math.round(progress.totalSeconds / 60)).toBe(50)
  expect(progress.value).toBeCloseTo(0.2, 1)

  const flow = makeTimerSnapshot({ status: 'RUNNING', phase: 'FOCUS', mode: 'FLOW' })
  expect(phaseProgress(flow, 30 * 60, 25 * 60).value).toBeCloseTo(0.2, 2)
})

test('should_show_the_now_panel_on_today_only_unless_kept_everywhere', () => {
  expect(nowPanelVisible('/', false)).toBe(true)
  expect(nowPanelVisible('/tasks', false)).toBe(false)
  expect(nowPanelVisible('/tasks', true)).toBe(true)
  expect(nowPanelVisible('/focus', true)).toBe(false)
})

test('should_show_ring_timer_and_today_total_in_the_panel_on_today', async () => {
  disposeApp = renderApp('/')

  const panel = await screen.findByRole('complementary', { name: 'Zamanlayıcı' })
  expect(await within(panel).findByText('Bölüm 3 yöntem taslağı')).toBeVisible()
  expect(within(panel).getByText('50 dk içinden kalan')).toBeVisible()
  expect(within(panel).getByRole('button', { name: 'Duraklat' })).toBeVisible()
  expect(within(panel).getByRole('button', { name: 'Dağıldım' })).toBeVisible()
  expect(await within(panel).findByLabelText('Bugünkü odak')).toHaveTextContent('1 sa 20 dk')
  expect(within(panel).getByText('2 / 8 sa')).toBeVisible()
  expect(screen.queryByRole('link', { name: /Çalışan zamanlayıcı/ })).toBeNull()
})

test('should_move_the_running_timer_into_the_rail_on_other_pages_and_back_when_kept_everywhere', async () => {
  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/appearance')

  const pill = await screen.findByRole('link', { name: /^Çalışan zamanlayıcı: Odak, \d\d:\d\d$/ })
  expect(pill).toHaveAttribute('href', '/focus')
  expect(screen.queryByRole('complementary', { name: 'Zamanlayıcı' })).toBeNull()

  const everywhere = screen.getByRole('switch', { name: 'Şimdi panelini her sayfada göster' })
  expect(everywhere).toHaveAttribute('aria-checked', 'false')
  await visitor.click(everywhere)

  expect(await screen.findByRole('complementary', { name: 'Zamanlayıcı' })).toBeVisible()
  await waitFor(() => expect(screen.queryByRole('link', { name: /Çalışan zamanlayıcı/ })).toBeNull())
  expect(window.localStorage.getItem(NOW_PANEL_EVERYWHERE_KEY)).toBe('true')
})
