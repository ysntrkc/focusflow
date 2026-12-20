import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import type { InviteResponse, InviteSummaryResponse } from '../api/schema'
import { apiUrl, defaultSettings, defaultTimerHandlers, tokens } from '../test/fixtures'
import { renderApp } from '../test/renderApp'

const invite: InviteSummaryResponse = {
  id: 'invite-1',
  email: 'misafir@example.com',
  status: 'PENDING',
  expiresAt: '2026-12-22T09:00:00Z',
}

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json({
    ...tokens, user: { ...tokens.user, role: 'ADMIN' },
  })),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  ...defaultTimerHandlers(),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  server.resetHandlers()
  vi.restoreAllMocks()
})
afterAll(() => server.close())

test('shows the new code and link once and lets the administrator copy them', async () => {
  const created: InviteResponse = {
    id: invite.id,
    code: 'tek-seferlik-kod',
    link: 'https://focusflow.example/register#code=tek-seferlik-kod',
    email: invite.email,
    expiresAt: invite.expiresAt,
  }
  let list: InviteSummaryResponse[] = []

  server.use(
    http.get(apiUrl('/invites'), () => HttpResponse.json(list)),
    http.post(apiUrl('/invites'), async ({ request }) => {
      expect(await request.json()).toEqual({ email: invite.email, expiresInDays: 7 })
      list = [invite]
      return HttpResponse.json(created, { status: 201 })
    }),
  )
  const admin = userEvent.setup()
  disposeApp = renderApp('/settings/invites')

  await admin.type(await screen.findByLabelText('E-posta (isteğe bağlı)'), invite.email ?? '')
  await admin.click(screen.getByRole('button', { name: 'Davet oluştur' }))

  expect(await screen.findByText(created.code)).toBeVisible()
  expect(screen.getAllByText(created.code)).toHaveLength(1)
  expect(screen.getByText(created.link)).toBeVisible()
  expect(screen.getByText('Davet kodu ve bağlantısı tekrar gösterilmeyecek.')).toBeVisible()
  await admin.click(screen.getByRole('button', { name: 'Kodu kopyala' }))
  expect(await navigator.clipboard.readText()).toBe(created.code)
  await admin.click(screen.getByRole('button', { name: 'Bağlantıyı kopyala' }))
  expect(await navigator.clipboard.readText()).toBe(created.link)

  await admin.click(screen.getByRole('button', { name: 'Kapat' }))
  expect(screen.queryByText(created.code)).toBeNull()
  expect(screen.queryByText(created.link)).toBeNull()
  expect(await screen.findByText('Bekliyor')).toBeVisible()

  const categories = within(screen.getByRole('navigation', { name: 'Ayar kategorileri' }))
  await admin.click(categories.getByRole('link', { name: 'Hesap' }))
  await admin.click(await categories.findByRole('link', { name: 'Yönetim' }))
  expect(await screen.findByText('Bekliyor')).toBeVisible()
  expect(screen.queryByText(created.code)).toBeNull()
  expect(screen.queryByText(created.link)).toBeNull()
})

test('requires confirmation and removes a revoked invite from pending', async () => {
  let summary = invite
  const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true)
  const revoke = vi.fn(() => {
    summary = { ...invite, status: 'REVOKED' }
    return new HttpResponse(null, { status: 204 })
  })
  server.use(
    http.get(apiUrl('/invites'), () => HttpResponse.json([summary])),
    http.delete(apiUrl('/invites/invite-1'), revoke),
  )
  const admin = userEvent.setup()
  disposeApp = renderApp('/settings/invites')

  const row = await screen.findByRole('listitem')
  const button = within(row).getByRole('button', { name: /davetini iptal et/i })
  await admin.click(button)
  expect(revoke).not.toHaveBeenCalled()
  expect(within(row).getByText('Bekliyor')).toBeVisible()
  await admin.click(button)

  expect(await within(row).findByText('İptal edildi')).toBeVisible()
  expect(within(row).queryByText('Bekliyor')).toBeNull()
  expect(within(row).queryByRole('button')).toBeNull()
  expect(confirm).toHaveBeenCalledTimes(2)
  await waitFor(() => expect(revoke).toHaveBeenCalledTimes(1))
})
