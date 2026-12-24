import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import type { ApiToken, CreatedApiToken, OAuthGrant } from '../api/assistants'
import { apiUrl, defaultSettings, defaultTimerHandlers, tokens } from '../test/fixtures'
import { renderApp } from '../test/renderApp'
import { READ_SCOPE_DESCRIPTION } from './scopeCopy'

const sampleGrant: OAuthGrant = {
  id: '01940000-0000-7000-8000-000000000801',
  clientName: 'Claude',
  clientHost: 'claude.ai',
  scopes: ['read'],
  createdAt: '2026-12-01T10:00:00Z',
  lastUsedAt: '2026-12-14T15:30:00Z',
}

const sampleToken: ApiToken = {
  id: '01940000-0000-7000-8000-000000000901',
  name: 'Tez betiği',
  scopes: ['read'],
  createdAt: '2026-12-02T09:00:00Z',
  expiresAt: '2027-03-02T09:00:00Z',
  lastUsedAt: undefined,
}

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl('/tags'), () => HttpResponse.json([])),
  http.get(apiUrl('/oauth/grants'), () => HttpResponse.json([])),
  http.get(apiUrl('/api-tokens'), () => HttpResponse.json([])),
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

test('should_linkToAssistantsPageFromSettings', async () => {
  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings')

  const categories = within(await screen.findByRole('navigation', { name: 'Ayar kategorileri' }))
  const link = categories.getByRole('link', { name: 'Asistanlar' })
  expect(link).toHaveAttribute('href', '/settings/assistants')

  await visitor.click(link)
  expect(await screen.findByRole('heading', { name: 'Asistanlar', level: 2 })).toBeVisible()
  expect(window.location.pathname).toBe('/settings/assistants')
})

test('should_switchGuideTabsAndCopyMcpUrl', async () => {
  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/assistants')

  const guide = within(await screen.findByRole('region', { name: 'Asistan bağla' }))
  const expectedUrl = `${window.location.origin}/mcp`
  const urlInput = guide.getByLabelText('Bağlayıcı adresi (URL)')
  expect(urlInput).toHaveValue(expectedUrl)
  expect(urlInput).toHaveAttribute('readonly')

  await visitor.click(guide.getByRole('button', { name: 'Kopyala' }))
  expect(await navigator.clipboard.readText()).toBe(expectedUrl)
  expect(await guide.findByRole('button', { name: 'Kopyalandı' })).toBeVisible()

  const claudeTab = guide.getByRole('tab', { name: 'Claude' })
  const chatgptTab = guide.getByRole('tab', { name: 'ChatGPT' })
  const claudeCodeTab = guide.getByRole('tab', { name: 'Claude Code' })

  expect(claudeTab).toHaveAttribute('aria-selected', 'true')
  expect(guide.getByRole('tabpanel')).toHaveTextContent(/Özel bağlayıcı ekle/i)
  expect(guide.getByRole('tabpanel')).toHaveTextContent(/Claude Desktop ve mobil/i)
  expect(guide.getByRole('tabpanel')).toHaveTextContent(READ_SCOPE_DESCRIPTION)

  claudeTab.focus()
  await visitor.tab()
  expect(guide.getByRole('tabpanel')).toHaveFocus()

  await visitor.click(chatgptTab)
  expect(chatgptTab).toHaveAttribute('aria-selected', 'true')
  expect(guide.getByRole('tabpanel')).toHaveTextContent(/Developer mode/i)
  expect(guide.getByRole('tabpanel')).toHaveTextContent(/ücretli plan/i)

  chatgptTab.focus()
  await visitor.keyboard('{ArrowRight}')
  expect(claudeCodeTab).toHaveAttribute('aria-selected', 'true')
  expect(claudeCodeTab).toHaveFocus()
  expect(guide.getByRole('tabpanel')).toHaveTextContent(`claude mcp add --transport http focusflow ${expectedUrl}`)
  expect(guide.getByRole('tabpanel')).toHaveTextContent('/mcp')
  expect(guide.getByRole('tabpanel')).toHaveTextContent('--header "Authorization: Bearer ff_pat_…"')
})

test('should_showEmptyStateListGrantsAndConfirmBeforeRevokingAndRefetching', async () => {
  let grants: OAuthGrant[] = []
  let getCount = 0
  const deleteSpy = vi.fn(() => {
    grants = []
    return new HttpResponse(null, { status: 204 })
  })

  server.use(
    http.get(apiUrl('/oauth/grants'), () => {
      getCount += 1
      return HttpResponse.json(grants)
    }),
    http.delete(apiUrl(`/oauth/grants/${sampleGrant.id}`), deleteSpy),
  )

  disposeApp = renderApp('/settings/assistants')
  const section = within(await screen.findByRole('region', { name: 'Bağlı uygulamalar' }))
  expect(await section.findByText('Henüz bağlı uygulama yok.')).toBeVisible()
  disposeApp()

  grants = [sampleGrant]
  getCount = 0
  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/assistants')

  const appsSection = within(await screen.findByRole('region', { name: 'Bağlı uygulamalar' }))
  expect(await appsSection.findByText('Claude')).toBeVisible()
  expect(appsSection.getByText('claude.ai')).toBeVisible()
  expect(appsSection.getByText('Yalnızca okuyabilir')).toBeVisible()
  expect(appsSection.getByText(/Bağlandı:/)).toBeVisible()
  expect(appsSection.getByText(/Son kullanım:/)).toBeVisible()

  await visitor.click(appsSection.getByRole('button', { name: 'Claude bağlantısını kes' }))
  const cancelDialog = within(screen.getByRole('dialog', { name: 'Bağlantıyı kes' }))
  await visitor.click(cancelDialog.getByRole('button', { name: 'Vazgeç' }))
  expect(deleteSpy).not.toHaveBeenCalled()

  await visitor.click(appsSection.getByRole('button', { name: 'Claude bağlantısını kes' }))
  const confirmDialog = within(screen.getByRole('dialog', { name: 'Bağlantıyı kes' }))
  await visitor.click(confirmDialog.getByRole('button', { name: 'Bağlantıyı kes' }))

  await waitFor(() => expect(deleteSpy).toHaveBeenCalledTimes(1))
  expect(await appsSection.findByText('Henüz bağlı uygulama yok.')).toBeVisible()
  expect(getCount).toBeGreaterThanOrEqual(2)
})

test('should_createShowOnceCopyListRevokePersonalTokensAndShowCapError', async () => {
  let tokenList: ApiToken[] = [sampleToken]
  let createBody: unknown
  let hitCap = false
  const rawTokenValue = 'ff_pat_super_secret_token_value_123456'

  const deleteSpy = vi.fn(({ params }: { params: Record<string, string | readonly string[] | undefined> }) => {
    tokenList = tokenList.filter((item) => item.id !== params.id)
    return new HttpResponse(null, { status: 204 })
  })

  server.use(
    http.get(apiUrl('/api-tokens'), () => HttpResponse.json(tokenList)),
    http.post(apiUrl('/api-tokens'), async ({ request }) => {
      createBody = await request.json()
      if (hitCap) {
        return HttpResponse.json(
          { status: 422, title: 'Unprocessable Entity', detail: 'At most 10 active API tokens are allowed' },
          { status: 422, headers: { 'Content-Type': 'application/problem+json' } },
        )
      }
      const created: CreatedApiToken = {
        id: '01940000-0000-7000-8000-000000000902',
        name: 'Claude Code',
        scopes: ['read'],
        createdAt: '2026-12-15T07:00:00Z',
        expiresAt: '2027-01-14T07:00:00Z',
        token: rawTokenValue,
      }
      tokenList = [
        {
          id: created.id,
          name: created.name,
          scopes: created.scopes,
          createdAt: created.createdAt,
          expiresAt: created.expiresAt,
        },
        ...tokenList,
      ]
      return HttpResponse.json(created, { status: 201 })
    }),
    http.delete(apiUrl('/api-tokens/:id'), deleteSpy),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/assistants')

  const section = within(await screen.findByRole('region', { name: 'Kişisel tokenlar' }))
  expect(await section.findByText('Tez betiği')).toBeVisible()
  expect(section.getByText('ff_pat_…')).toBeVisible()
  expect(section.getByText('Henüz kullanılmadı')).toBeVisible()

  await visitor.type(section.getByLabelText('Token adı'), 'Claude Code')
  await visitor.selectOptions(section.getByLabelText('Süre'), '30')
  await visitor.click(section.getByRole('button', { name: 'Token oluştur' }))

  const tokenDialog = within(await screen.findByRole('dialog', { name: 'Kişisel token oluşturuldu' }))
  expect(tokenDialog.getByText('Bunu bir daha göremeyeceksin')).toBeVisible()
  expect(tokenDialog.getByLabelText('Token')).toHaveValue(rawTokenValue)
  expect(createBody).toEqual({ name: 'Claude Code', expiresInDays: 30, scopes: ['read'] })

  await visitor.click(tokenDialog.getByRole('button', { name: 'Kopyala' }))
  expect(await navigator.clipboard.readText()).toBe(rawTokenValue)
  expect(await tokenDialog.findByRole('button', { name: 'Kopyalandı' })).toBeVisible()

  await visitor.click(tokenDialog.getByRole('button', { name: 'Tamam' }))
  expect(screen.queryByDisplayValue(rawTokenValue)).toBeNull()
  expect(await section.findByText('Claude Code')).toBeVisible()

  // Revoke the newly created token with confirmation.
  await visitor.click(section.getByRole('button', { name: 'Claude Code tokenını iptal et' }))

  const revokeDialog = within(screen.getByRole('dialog', { name: 'Tokenı iptal et' }))
  await visitor.click(revokeDialog.getByRole('button', { name: 'İptal et' }))

  await waitFor(() => expect(deleteSpy).toHaveBeenCalledTimes(1))
  await waitFor(() => expect(section.queryByText('Claude Code')).toBeNull())

  // Test the 10-token cap 422 message.
  hitCap = true
  await visitor.type(section.getByLabelText('Token adı'), '11. token')
  await visitor.click(section.getByRole('button', { name: 'Token oluştur' }))

  expect(await section.findByRole('alert')).toHaveTextContent('At most 10 active API tokens are allowed')
})

test('should_ignoreSynchronousDoubleSubmit_when_creatingPersonalToken', async () => {
  let releaseCreate: (() => void) | undefined
  let createCount = 0
  const createSpy = vi.fn(async () => {
    createCount += 1
    if (createCount === 1) {
      await new Promise<void>((resolve) => {
        releaseCreate = resolve
      })
    }
    const created: CreatedApiToken = {
      id: `01940000-0000-7000-8000-00000000091${createCount}`,
      name: `Token ${createCount}`,
      scopes: ['read'],
      createdAt: '2026-12-15T07:00:00Z',
      expiresAt: '2027-03-15T07:00:00Z',
      token: `ff_pat_secret_${createCount}`,
    }
    return HttpResponse.json(created, { status: 201 })
  })

  server.use(
    http.post(apiUrl('/api-tokens'), createSpy),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/assistants')

  const section = within(await screen.findByRole('region', { name: 'Kişisel tokenlar' }))
  await visitor.type(section.getByLabelText('Token adı'), 'Çift tık')
  const submitButton = section.getByRole('button', { name: 'Token oluştur' })

  act(() => {
    submitButton.click()
    submitButton.click()
  })

  await waitFor(() => expect(createSpy).toHaveBeenCalledTimes(1))
  releaseCreate?.()

  const dialog = within(await screen.findByRole('dialog', { name: 'Kişisel token oluşturuldu' }))
  expect(dialog.getByLabelText('Token')).toHaveValue('ff_pat_secret_1')
  expect(createSpy).toHaveBeenCalledTimes(1)

  // After settling and closing, another token can be created.
  await visitor.click(dialog.getByRole('button', { name: 'Tamam' }))
  await visitor.type(section.getByLabelText('Token adı'), 'İkinci token')
  await visitor.click(section.getByRole('button', { name: 'Token oluştur' }))
  expect(await screen.findByRole('dialog', { name: 'Kişisel token oluşturuldu' })).toBeVisible()
  expect(createSpy).toHaveBeenCalledTimes(2)
})

test('should_lockRevokeDialogsWhilePendingAndShowFailureInsideDialog', async () => {
  let releaseGrantDelete: (() => void) | undefined
  let releaseTokenDelete: (() => void) | undefined

  server.use(
    http.get(apiUrl('/oauth/grants'), () => HttpResponse.json([sampleGrant])),
    http.get(apiUrl('/api-tokens'), () => HttpResponse.json([sampleToken])),
    http.delete(apiUrl(`/oauth/grants/${sampleGrant.id}`), async () => {
      await new Promise<void>((resolve) => {
        releaseGrantDelete = resolve
      })
      return HttpResponse.json(
        { status: 500, title: 'Internal Server Error', detail: 'Bağlantı kesme hatası' },
        { status: 500, headers: { 'Content-Type': 'application/problem+json' } },
      )
    }),
    http.delete(apiUrl(`/api-tokens/${sampleToken.id}`), async () => {
      await new Promise<void>((resolve) => {
        releaseTokenDelete = resolve
      })
      return HttpResponse.json(
        { status: 500, title: 'Internal Server Error', detail: 'Token iptal hatası' },
        { status: 500, headers: { 'Content-Type': 'application/problem+json' } },
      )
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/assistants')

  // Connected app revoke dialog stays locked while DELETE is in flight.
  const appsSection = within(await screen.findByRole('region', { name: 'Bağlı uygulamalar' }))
  await visitor.click(await appsSection.findByRole('button', { name: 'Claude bağlantısını kes' }))
  const grantDialogEl = screen.getByRole('dialog', { name: 'Bağlantıyı kes' })
  const grantDialog = within(grantDialogEl)

  await visitor.click(grantDialog.getByRole('button', { name: 'Bağlantıyı kes' }))

  await waitFor(() => expect(grantDialog.getByRole('button', { name: 'Vazgeç' })).toBeDisabled())
  expect(grantDialog.getByRole('button', { name: 'Kapat' })).toBeDisabled()

  await visitor.keyboard('{Escape}')
  fireEvent.mouseDown(grantDialogEl)
  expect(screen.getByRole('dialog', { name: 'Bağlantıyı kes' })).toBeVisible()

  releaseGrantDelete?.()
  expect(await grantDialog.findByRole('alert')).toHaveTextContent('Bağlantı kesme hatası')
  expect(grantDialog.getByRole('button', { name: 'Vazgeç' })).toBeEnabled()
  await visitor.click(grantDialog.getByRole('button', { name: 'Vazgeç' }))
  expect(screen.queryByRole('dialog', { name: 'Bağlantıyı kes' })).toBeNull()

  // Personal token revoke dialog stays locked while DELETE is in flight.
  const tokensSection = within(screen.getByRole('region', { name: 'Kişisel tokenlar' }))
  await visitor.click(await tokensSection.findByRole('button', { name: 'Tez betiği tokenını iptal et' }))
  const tokenDialogEl = screen.getByRole('dialog', { name: 'Tokenı iptal et' })
  const tokenDialog = within(tokenDialogEl)

  await visitor.click(tokenDialog.getByRole('button', { name: 'İptal et' }))

  await waitFor(() => expect(tokenDialog.getByRole('button', { name: 'Vazgeç' })).toBeDisabled())
  expect(tokenDialog.getByRole('button', { name: 'Kapat' })).toBeDisabled()

  await visitor.keyboard('{Escape}')
  fireEvent.mouseDown(tokenDialogEl)
  expect(screen.getByRole('dialog', { name: 'Tokenı iptal et' })).toBeVisible()

  releaseTokenDelete?.()
  expect(await tokenDialog.findByRole('alert')).toHaveTextContent('Token iptal hatası')
  expect(tokenDialog.getByRole('button', { name: 'Vazgeç' })).toBeEnabled()
  await visitor.click(tokenDialog.getByRole('button', { name: 'Vazgeç' }))
  expect(screen.queryByRole('dialog', { name: 'Tokenı iptal et' })).toBeNull()
})

test('should_restoreFocusAndExposeUniqueRevokeNames_acrossAllThreeDialogs', async () => {
  const secondGrant: OAuthGrant = {
    id: '01940000-0000-7000-8000-000000000802',
    clientName: 'ChatGPT',
    clientHost: 'chatgpt.com',
    scopes: ['read'],
    createdAt: '2026-12-03T10:00:00Z',
    lastUsedAt: '2026-12-13T10:00:00Z',
  }
  const secondToken: ApiToken = {
    id: '01940000-0000-7000-8000-000000000902',
    name: 'Claude Code',
    scopes: ['read'],
    createdAt: '2026-12-04T09:00:00Z',
    expiresAt: '2027-03-04T09:00:00Z',
    lastUsedAt: undefined,
  }

  let grants: OAuthGrant[] = [sampleGrant, secondGrant]
  let tokenList: ApiToken[] = [sampleToken, secondToken]

  server.use(
    http.get(apiUrl('/oauth/grants'), () => HttpResponse.json(grants)),
    http.delete(apiUrl('/oauth/grants/:id'), ({ params }) => {
      grants = grants.filter((item) => item.id !== params.id)
      return new HttpResponse(null, { status: 204 })
    }),
    http.get(apiUrl('/api-tokens'), () => HttpResponse.json(tokenList)),
    http.post(apiUrl('/api-tokens'), () =>
      HttpResponse.json(
        {
          id: '01940000-0000-7000-8000-000000000903',
          name: 'Yeni betik',
          scopes: ['read'],
          createdAt: '2026-12-15T07:00:00Z',
          expiresAt: '2027-03-15T07:00:00Z',
          token: 'ff_pat_focus_test_token',
        } satisfies CreatedApiToken,
        { status: 201 },
      ),
    ),
    http.delete(apiUrl('/api-tokens/:id'), ({ params }) => {
      tokenList = tokenList.filter((item) => item.id !== params.id)
      return new HttpResponse(null, { status: 204 })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/assistants')

  // Finding #9: unique accessible names on multiple rows.
  const appsSection = within(await screen.findByRole('region', { name: 'Bağlı uygulamalar' }))
  const claudeRevokeBtn = await appsSection.findByRole('button', { name: 'Claude bağlantısını kes' })
  expect(appsSection.getByRole('button', { name: 'ChatGPT bağlantısını kes' })).toBeVisible()
  expect(appsSection.queryByRole('button', { name: 'Bağlantıyı kes' })).toBeNull()

  const tokensSection = within(screen.getByRole('region', { name: 'Kişisel tokenlar' }))
  expect(await tokensSection.findByRole('button', { name: 'Tez betiği tokenını iptal et' })).toBeVisible()
  expect(tokensSection.getByRole('button', { name: 'Claude Code tokenını iptal et' })).toBeVisible()
  expect(tokensSection.queryByRole('button', { name: 'İptal et' })).toBeNull()

  // Finding #7 (ConnectedApps): revoking first row moves focus to next row's button.
  await visitor.click(claudeRevokeBtn)
  await visitor.click(within(screen.getByRole('dialog', { name: 'Bağlantıyı kes' })).getByRole('button', { name: 'Bağlantıyı kes' }))
  await waitFor(() => {
    expect(appsSection.getByRole('button', { name: 'ChatGPT bağlantısını kes' })).toHaveFocus()
  })

  // Finding #7 (ConnectedApps): revoking last remaining row moves focus to section heading.
  await visitor.click(appsSection.getByRole('button', { name: 'ChatGPT bağlantısını kes' }))
  await visitor.click(within(screen.getByRole('dialog', { name: 'Bağlantıyı kes' })).getByRole('button', { name: 'Bağlantıyı kes' }))
  await waitFor(() => {
    expect(appsSection.getByRole('heading', { name: 'Bağlı uygulamalar' })).toHaveFocus()
  })

  // Finding #7 (Created-token dialog): closing returns focus to #personal-token-name.
  const nameInput = tokensSection.getByLabelText('Token adı')
  await visitor.type(nameInput, 'Yeni betik')
  await visitor.click(tokensSection.getByRole('button', { name: 'Token oluştur' }))
  const createdDialog = within(await screen.findByRole('dialog', { name: 'Kişisel token oluşturuldu' }))
  await visitor.click(createdDialog.getByRole('button', { name: 'Tamam' }))
  await waitFor(() => {
    expect(nameInput).toHaveFocus()
  })

  // Finding #7 (PersonalTokens): revoking last row moves focus to previous row's button.
  await visitor.click(tokensSection.getByRole('button', { name: 'Claude Code tokenını iptal et' }))
  await visitor.click(within(screen.getByRole('dialog', { name: 'Tokenı iptal et' })).getByRole('button', { name: 'İptal et' }))
  await waitFor(() => {
    expect(tokensSection.getByRole('button', { name: 'Tez betiği tokenını iptal et' })).toHaveFocus()
  })

  // Finding #7 (PersonalTokens): revoking only remaining row moves focus to section heading.
  await visitor.click(tokensSection.getByRole('button', { name: 'Tez betiği tokenını iptal et' }))
  await visitor.click(within(screen.getByRole('dialog', { name: 'Tokenı iptal et' })).getByRole('button', { name: 'İptal et' }))
  await waitFor(() => {
    expect(tokensSection.getByRole('heading', { name: 'Kişisel tokenlar' })).toHaveFocus()
  })
})

test('should_selectScopesForPersonalTokenAndDisplayScopesInList', async () => {
  let createBody: unknown
  let tokenList: ApiToken[] = [
    {
      id: '01940000-0000-7000-8000-000000000951',
      name: 'GPU betiği',
      scopes: ['runs:write', 'words:write'],
      createdAt: '2026-12-10T09:00:00Z',
      expiresAt: '2027-03-10T09:00:00Z',
    },
  ]
  server.use(
    http.get(apiUrl('/api-tokens'), () => HttpResponse.json(tokenList)),
    http.post(apiUrl('/api-tokens'), async ({ request }) => {
      createBody = await request.json()
      const body = createBody as { name: string; scopes: string[] }
      const created: CreatedApiToken = {
        id: '01940000-0000-7000-8000-000000000952',
        name: body.name,
        scopes: body.scopes,
        createdAt: '2026-12-15T07:00:00Z',
        expiresAt: '2027-03-15T07:00:00Z',
        token: 'ff_pat_write_only_secret',
      }
      tokenList = [created, ...tokenList]
      return HttpResponse.json(created, { status: 201 })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/assistants')

  const section = within(await screen.findByRole('region', { name: 'Kişisel tokenlar' }))
  expect(await section.findByText('GPU betiği')).toBeVisible()
  expect(section.getByText('runs:write')).toBeVisible()
  expect(section.getByText('words:write')).toBeVisible()

  const readBox = section.getByLabelText('Okuma (MCP)')
  const runsBox = section.getByLabelText('Deney koşuları (yazma)')
  const wordsBox = section.getByLabelText('Kelime sayımı (yazma)')
  expect(readBox).toBeChecked()
  expect(runsBox).not.toBeChecked()
  expect(wordsBox).not.toBeChecked()

  await visitor.type(section.getByLabelText('Token adı'), 'Eğitim sunucusu')
  // Unchecking the only scope disables submit and shows hint.
  await visitor.click(readBox)
  expect(section.getByText('En az bir kapsam seç.')).toBeVisible()
  expect(section.getByRole('button', { name: 'Token oluştur' })).toBeDisabled()

  // Selecting runs:write and words:write creates a write-only token.
  await visitor.click(runsBox)
  await visitor.click(wordsBox)
  await visitor.click(section.getByRole('button', { name: 'Token oluştur' }))

  await screen.findByRole('dialog', { name: 'Kişisel token oluşturuldu' })
  expect(createBody).toEqual({
    name: 'Eğitim sunucusu',
    expiresInDays: 90,
    scopes: ['runs:write', 'words:write'],
  })
})

test('should_showTaskWrites_when_aGrantAllowsThem', async () => {
  server.use(
    http.get(apiUrl('/oauth/grants'), () =>
      HttpResponse.json([{ ...sampleGrant, scopes: ['read', 'tasks:write'] }]),
    ),
  )
  disposeApp = renderApp('/settings/assistants')

  const section = within(await screen.findByRole('region', { name: 'Bağlı uygulamalar' }))
  expect(await section.findByText('Okuyabilir, görev ekleyip düzenleyebilir')).toBeVisible()
})

test('should_keepReadWithTaskWrites_when_pickingTokenScopes', async () => {
  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/assistants')

  const section = within(await screen.findByRole('region', { name: 'Kişisel tokenlar' }))
  const readBox = section.getByLabelText('Okuma (MCP)')
  const tasksBox = section.getByLabelText('Görev ekleme ve düzenleme (MCP)')

  await visitor.click(readBox)
  await visitor.click(tasksBox)
  expect(readBox).toBeChecked()
  expect(tasksBox).toBeChecked()

  await visitor.click(readBox)
  expect(readBox).not.toBeChecked()
  expect(tasksBox).not.toBeChecked()
})
