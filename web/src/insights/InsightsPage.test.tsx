import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test } from 'vitest'
import type { InsightsResponse } from '../api/insights'
import {
  apiUrl,
  defaultSettings,
  defaultTimerHandlers,
  makeProject,
  tokens,
} from '../test/fixtures'
import { renderApp } from '../test/renderApp'

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl('/tasks'), () => HttpResponse.json([])),
  http.get(apiUrl('/sessions'), () => HttpResponse.json([])),
  ...defaultTimerHandlers(),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  server.resetHandlers()
})
afterAll(() => server.close())

const sampleInsights12: InsightsResponse = {
  heatmap: [
    { weekday: 1, hour: 9, focusedSeconds: 5400, avgRating: 4.5 },
    { weekday: 2, hour: 23, focusedSeconds: 1800, avgRating: 3.0 },
    { weekday: 3, hour: 0, focusedSeconds: 1800, avgRating: 3.0 },
  ],
  weeks: [
    { weekStart: '2026-12-07', focusedSeconds: 18000, goalSeconds: 36000 },
    { weekStart: '2026-12-14', focusedSeconds: 39600, goalSeconds: 36000 },
  ],
  byProject: [
    {
      projectId: '01940000-0000-7000-8000-000000000001',
      name: 'Yüksek lisans tezi',
      weeks: [14400, 32400],
    },
    {
      projectId: null,
      name: 'Projesiz',
      weeks: [3600, 7200],
    },
  ],
  estimateAccuracy: {
    tasks: 6,
    ratio: 1.25,
  },
}

test('renders plain SVG heatmap, weekly goal chart, project lines, estimate accuracy, and switches week ranges', async () => {
  const requestedWeeks: string[] = []
  server.use(
    http.get(apiUrl('/projects'), () => HttpResponse.json([makeProject()])),
    http.get(apiUrl('/insights'), ({ request }) => {
      const weeks = new URL(request.url).searchParams.get('weeks') ?? ''
      requestedWeeks.push(weeks)
      if (weeks === '52') {
        return HttpResponse.json({
          ...sampleInsights12,
          estimateAccuracy: null,
          byProject: [],
        } satisfies InsightsResponse)
      }
      return HttpResponse.json(sampleInsights12)
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/insights')

  expect(await screen.findByRole('heading', { name: 'Analiz' })).toBeVisible()
  expect(await screen.findByText('1,25×')).toBeVisible()
  expect(screen.getByText('6 tamamlanan görevde gerçekleşen / tahmin oranı')).toBeVisible()

  expect(screen.getByRole('img', { name: '7 gün 24 saat odak yoğunluğu ısı haritası' })).toBeVisible()
  expect(screen.getByText(/saat bazında/i)).toBeVisible()
  expect(screen.getByRole('img', { name: 'Haftalık odak ve hedef sütun grafiği' })).toBeVisible()
  expect(screen.getByRole('img', { name: 'Projelere göre haftalık odak çizgi grafiği' })).toBeVisible()
  expect(screen.getByText('Yüksek lisans tezi')).toBeVisible()
  expect(screen.getByText('Projesiz')).toBeVisible()
  expect(requestedWeeks).toContain('12')

  await visitor.click(screen.getByRole('button', { name: '52 hafta' }))

  await waitFor(() => {
    expect(requestedWeeks).toContain('52')
  })
  expect(await screen.findByText('Bu dönemde tahminli ve odaklı tamamlanan görev yok.')).toBeVisible()
  expect(screen.getByText('Bu dönemde kayıtlı proje odağı yok.')).toBeVisible()
})
