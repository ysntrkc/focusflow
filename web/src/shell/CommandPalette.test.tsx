import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import { todayInTimeZone } from '../lib/date'
import type { TimerCommand } from '../api/timer'
import { apiUrl, createIdleEventsResponse, defaultSettings, defaultTimerHandlers, makeTask, makeTimerSnapshot, tokens } from '../test/fixtures'
import { renderApp } from '../test/renderApp'
import { isPaletteShortcut } from './CommandPalette'

const today = todayInTimeZone(defaultSettings.timeZone)
const task = makeTask({ id: 'task-thesis', title: 'Görüşme notlarını düzenle' })

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl(`/day-plans/${today}`), () => HttpResponse.json({ date: today, taskIds: [] })),
  http.get(apiUrl('/tasks'), () => HttpResponse.json([task])),
  http.get(apiUrl('/tags'), () => HttpResponse.json([])),
  http.get(apiUrl('/projects'), () => HttpResponse.json([])),
  http.get(apiUrl('/milestones'), () => HttpResponse.json([])),
  http.get(apiUrl('/sessions'), () => HttpResponse.json([])),
  http.get(apiUrl('/weeks/:weekStart'), () => HttpResponse.json(null, { status: 404 })),
  ...defaultTimerHandlers(),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'bypass' }))
afterEach(() => {
  disposeApp?.()
  server.resetHandlers()
})
afterAll(() => server.close())

test('should_match_cmd_k_on_mac_and_ctrl_k_elsewhere', () => {
  const key = { key: 'k', metaKey: false, ctrlKey: false, altKey: false, shiftKey: false }
  expect(isPaletteShortcut({ ...key, metaKey: true }, true)).toBe(true)
  expect(isPaletteShortcut({ ...key, ctrlKey: true }, true)).toBe(false)
  expect(isPaletteShortcut({ ...key, ctrlKey: true }, false)).toBe(true)
  expect(isPaletteShortcut({ ...key, ctrlKey: true, shiftKey: true }, false)).toBe(false)
})

test('should_open_with_ctrl_k_and_go_to_a_page_typed_without_accents', async () => {
  const visitor = userEvent.setup()
  disposeApp = renderApp('/')
  await screen.findByRole('navigation', { name: 'Ana gezinme' })

  fireEvent.keyDown(window, { key: 'k', ctrlKey: true })
  const palette = await screen.findByRole('dialog', { name: 'Komut paleti' })
  const input = within(palette).getByRole('combobox', { name: 'Komut paleti' })
  await waitFor(() => expect(input).toHaveFocus())
  expect(within(palette).getByRole('option', { name: /Hızlı ekle/ })).toBeVisible()

  await visitor.type(input, 'gecmis')
  expect(within(palette).getAllByRole('option')).toHaveLength(1)
  await visitor.keyboard('{Enter}')

  await waitFor(() => expect(window.location.pathname).toBe('/history'))
  expect(screen.queryByRole('dialog', { name: 'Komut paleti' })).toBeNull()
})

test('should_find_an_active_task_and_open_focus_on_it', async () => {
  const visitor = userEvent.setup()
  disposeApp = renderApp('/')

  await visitor.click(await screen.findByRole('button', { name: 'Ara veya komut çalıştır' }))
  const palette = await screen.findByRole('dialog', { name: 'Komut paleti' })
  await visitor.type(within(palette).getByRole('combobox'), 'görüşme')

  const option = await within(palette).findByRole('option', { name: /Görüşme notlarını düzenle/ })
  await visitor.click(option)

  await waitFor(() => expect(window.location.pathname).toBe('/focus'))
  expect(window.location.search).toBe('?task=task-thesis')
})

test('should_show_an_empty_state_and_move_selection_with_arrows', async () => {
  const visitor = userEvent.setup()
  disposeApp = renderApp('/')
  await screen.findByRole('navigation', { name: 'Ana gezinme' })

  fireEvent.keyDown(window, { key: 'k', ctrlKey: true })
  const palette = await screen.findByRole('dialog', { name: 'Komut paleti' })
  const input = within(palette).getByRole('combobox')
  const options = within(palette).getAllByRole('option')
  expect(options[0]).toHaveAttribute('aria-selected', 'true')
  await visitor.keyboard('{ArrowDown}')
  expect(within(palette).getAllByRole('option')[1]).toHaveAttribute('aria-selected', 'true')

  await visitor.type(input, 'zzzz')
  expect(within(palette).getByText('Eşleşen bir şey yok.')).toBeVisible()
})

test('should_switch_the_running_session_to_the_picked_task', async () => {
  const other = makeTask({ id: 'task-other', title: 'Literatür taraması' })
  const running = makeTimerSnapshot({
    version: 3,
    status: 'RUNNING',
    phase: 'FOCUS',
    taskId: task.id,
    endsAt: new Date(Date.now() + 10 * 60 * 1000).toISOString(),
  })
  const commands: TimerCommand[] = []
  server.use(
    http.get(apiUrl('/tasks'), () => HttpResponse.json([task, other])),
    http.get(apiUrl('/timer'), () => HttpResponse.json(running)),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(running)),
    http.post(apiUrl('/timer/commands'), async ({ request }) => {
      const body = await request.json() as TimerCommand
      commands.push(body)
      return HttpResponse.json({ ...running, version: 4, taskId: other.id })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/tasks')
  await screen.findByRole('navigation', { name: 'Ana gezinme' })
  await screen.findByRole('link', { name: /Çalışan zamanlayıcı/ })

  fireEvent.keyDown(window, { key: 'k', ctrlKey: true })
  const palette = await screen.findByRole('dialog', { name: 'Komut paleti' })
  await visitor.type(within(palette).getByRole('combobox'), 'literatur')
  await visitor.keyboard('{Enter}')

  await waitFor(() => expect(commands[0]).toMatchObject({ type: 'SWITCH_TASK', taskId: other.id }))
  await waitFor(() => expect(window.location.pathname).toBe('/focus'))
  expect(window.location.search).toBe('')
})

test('should_scroll_the_selected_option_into_view', async () => {
  const scrollIntoView = vi.fn()
  Element.prototype.scrollIntoView = scrollIntoView
  const visitor = userEvent.setup()
  disposeApp = renderApp('/')
  await screen.findByRole('navigation', { name: 'Ana gezinme' })

  fireEvent.keyDown(window, { key: 'k', ctrlKey: true })
  const palette = await screen.findByRole('dialog', { name: 'Komut paleti' })
  await waitFor(() => expect(within(palette).getByRole('combobox')).toHaveFocus())
  scrollIntoView.mockClear()
  await visitor.keyboard('{ArrowUp}')

  const options = within(palette).getAllByRole('option')
  expect(options.at(-1)).toHaveAttribute('aria-selected', 'true')
  expect(scrollIntoView).toHaveBeenCalledWith({ block: 'nearest' })
  delete (Element.prototype as Partial<Element>).scrollIntoView
})
