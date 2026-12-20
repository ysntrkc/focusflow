import { QueryClient } from '@tanstack/react-query'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, expect, test, vi } from 'vitest'
import type { CreateTagRequest, Tag, UpdateTagRequest, UserSettings } from '../api/phase1'
import { queryKeys } from '../api/queries'
import { LOCALE_STORAGE_KEY, setLocale } from '../i18n'
import * as changeLocaleModule from '../i18n/changeLocale'
import { apiUrl, defaultSettings, defaultTimerHandlers, tokens } from '../test/fixtures'
import { renderApp } from '../test/renderApp'
import { SOUND_SETTINGS_STORAGE_KEY, readSoundSettings } from '../timer/soundSettings'

const server = setupServer(
  http.post(apiUrl('/auth/refresh'), () => HttpResponse.json(tokens)),
  http.get(apiUrl('/settings'), () => HttpResponse.json(defaultSettings)),
  http.get(apiUrl('/tags'), () => HttpResponse.json([])),
  ...defaultTimerHandlers(),
)
let disposeApp: (() => void) | undefined

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  disposeApp?.()
  server.resetHandlers()
})
afterAll(() => server.close())

test('should_autosave_focus_length_when_the_field_loses_focus', async () => {
  const saved: UserSettings[] = []
  server.use(
    http.put(apiUrl('/settings'), async ({ request }) => {
      const body = await request.json() as UserSettings
      saved.push(body)
      return HttpResponse.json(body)
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/focus')

  const focusInput = await screen.findByLabelText('Odak süresi (dk)')
  expect(focusInput).toHaveValue(25)
  expect(screen.queryByRole('link', { name: 'Yönetim' })).toBeNull()
  expect(screen.queryByRole('link', { name: 'Masaüstü' })).toBeNull()

  await visitor.clear(focusInput)
  await visitor.type(focusInput, '50')
  expect(saved).toHaveLength(0)
  await visitor.tab()

  await waitFor(() => {
    expect(saved).toEqual([{ ...defaultSettings, focusMinutes: 50 }])
  })
  expect(await screen.findByRole('status')).toHaveTextContent('Kaydedildi')
})

test('should_apply_a_preset_and_reject_out_of_range_values', async () => {
  const saved: UserSettings[] = []
  server.use(
    http.put(apiUrl('/settings'), async ({ request }) => {
      const body = await request.json() as UserSettings
      saved.push(body)
      return HttpResponse.json(body)
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/focus')

  await visitor.click(await screen.findByRole('button', { name: /Derin çalışma/ }))
  await waitFor(() => {
    expect(saved.at(-1)).toMatchObject({ focusMinutes: 50, shortBreakMinutes: 10, longBreakMinutes: 20 })
  })

  const focusInput = screen.getByLabelText('Odak süresi (dk)')
  await visitor.clear(focusInput)
  await visitor.type(focusInput, '0{Enter}')
  expect(await screen.findByText(/tam sayı olmalı/)).toBeVisible()
  expect(saved).toHaveLength(1)
})

test('should_send_a_change_made_during_a_save_after_it_without_undoing_the_first', async () => {
  const saved: UserSettings[] = []
  let releaseFirst: (() => void) | undefined
  server.use(
    http.put(apiUrl('/settings'), async ({ request }) => {
      const body = await request.json() as UserSettings
      saved.push(body)
      if (saved.length === 1) await new Promise<void>((resolve) => { releaseFirst = resolve })
      return HttpResponse.json(body)
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/focus')

  const focusInput = await screen.findByLabelText('Odak süresi (dk)')
  await visitor.clear(focusInput)
  await visitor.type(focusInput, '50{Enter}')
  await waitFor(() => expect(saved).toHaveLength(1))

  const shortBreak = screen.getByLabelText('Kısa mola (dk)')
  await visitor.clear(shortBreak)
  await visitor.type(shortBreak, '10{Enter}')
  expect(saved).toHaveLength(1)
  expect(focusInput).toHaveValue(50)

  releaseFirst?.()
  await waitFor(() => expect(saved).toHaveLength(2))
  expect(saved[1]).toEqual({ ...defaultSettings, focusMinutes: 50, shortBreakMinutes: 10 })
  expect(await screen.findByRole('status')).toHaveTextContent('Kaydedildi')
  expect(focusInput).toHaveValue(50)
  expect(shortBreak).toHaveValue(10)
})

test('should_offer_retry_when_region_settings_fail_to_load', async () => {
  let fail = true
  server.use(
    http.get(apiUrl('/settings'), () => (fail ? HttpResponse.error() : HttpResponse.json(defaultSettings))),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/language')

  expect(await screen.findByText('Ayarlar yüklenemedi. Tekrar deneyin.')).toBeVisible()
  expect(screen.getByLabelText('Saat dilimi')).toBeDisabled()
  fail = false
  await visitor.click(screen.getByRole('button', { name: 'Tekrar dene' }))
  await waitFor(() => expect(screen.getByLabelText('Saat dilimi')).toBeEnabled())
})

test('should_autosave_time_zone_when_changed', async () => {
  let saved: UserSettings | undefined
  server.use(
    http.put(apiUrl('/settings'), async ({ request }) => {
      saved = await request.json() as UserSettings
      return HttpResponse.json(saved)
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/language')

  const zone = await screen.findByLabelText('Saat dilimi')
  await waitFor(() => expect(zone).toHaveValue('Europe/Istanbul'))
  await visitor.selectOptions(zone, 'Europe/Berlin')

  await waitFor(() => {
    expect(saved).toEqual({ ...defaultSettings, timeZone: 'Europe/Berlin' })
  })
})

test('should_add_rename_recolor_and_delete_a_tag', async () => {
  let tags: Tag[] = []
  const writes: { method: string; version: string | null; body?: unknown }[] = []
  server.use(
    http.get(apiUrl('/tags'), () => HttpResponse.json(tags)),
    http.post(apiUrl('/tags'), async ({ request }) => {
      const body = await request.json() as CreateTagRequest
      writes.push({ method: 'POST', version: request.headers.get('If-Match'), body })
      tags = [{ ...body, version: 1 }]
      return HttpResponse.json(tags[0], { status: 201 })
    }),
    http.patch(apiUrl('/tags/:id'), async ({ request }) => {
      const body = await request.json() as UpdateTagRequest
      writes.push({ method: 'PATCH', version: request.headers.get('If-Match'), body })
      const updated = { ...tags[0]!, ...body, version: 2 }
      tags = [updated]
      return HttpResponse.json(updated)
    }),
    http.delete(apiUrl('/tags/:id'), ({ request }) => {
      writes.push({ method: 'DELETE', version: request.headers.get('If-Match') })
      if (request.headers.get('If-Match') === '2') {
        tags = [{ ...tags[0]!, version: 3 }]
        return HttpResponse.json({ serverVersion: 3 }, {
          status: 409,
          headers: { 'Content-Type': 'application/problem+json' },
        })
      }
      tags = []
      return new HttpResponse(null, { status: 204 })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/tags')
  const section = within(await screen.findByRole('region', { name: 'Etiketler' }))

  await visitor.type(section.getByLabelText('Yeni etiket adı'), 'Literatür')
  await visitor.click(section.getByRole('radio', { name: 'DAB kahve' }))
  await visitor.click(section.getByRole('button', { name: 'Etiket ekle' }))
  expect(await section.findByText('Literatür')).toBeVisible()
  expect(writes[0]).toEqual({
    method: 'POST', version: null,
    body: { id: tags[0]?.id, name: 'Literatür', color: '#8C5A2E' },
  })

  expect(tags[0]?.id).toMatch(/^[\da-f]{8}-[\da-f]{4}-7[\da-f]{3}-[89ab][\da-f]{3}-[\da-f]{12}$/)

  await visitor.click(section.getByRole('button', { name: 'Literatür düzenle' }))
  const form = within(screen.getByRole('dialog', { name: 'Etiketi düzenle' }))
  await visitor.clear(form.getByLabelText('Etiket adı'))
  await visitor.type(form.getByLabelText('Etiket adı'), 'Makale')
  await visitor.click(form.getByRole('radio', { name: 'Eozin gül' }))
  await visitor.click(form.getByRole('button', { name: 'Kaydet' }))
  expect(await section.findByText('Makale')).toBeVisible()
  expect(writes[1]).toEqual({ method: 'PATCH', version: '1', body: { name: 'Makale', color: '#C2486F' } })

  await visitor.click(section.getByRole('button', { name: 'Makale sil' }))
  const confirmation = within(screen.getByRole('dialog', { name: 'Etiketi sil' }))
  expect(confirmation.getByText(/Makale/)).toBeVisible()
  expect(writes).toHaveLength(2)
  await visitor.click(confirmation.getByRole('button', { name: 'Silmeyi onayla' }))
  expect(await confirmation.findByRole('alert')).toHaveTextContent('Etiket başka bir yerde değişti')
  await visitor.click(confirmation.getByRole('button', { name: 'Silmeyi onayla' }))
  await waitFor(() => expect(section.queryByText('Makale')).toBeNull())
  expect(writes[2]).toEqual({ method: 'DELETE', version: '2' })
  expect(writes[3]).toEqual({ method: 'DELETE', version: '3' })
})

test('should_retry_tag_edits_with_the_reviewed_version_until_the_user_confirms_again', async () => {
  let tag: Tag = { id: 'tag-reading', name: 'Okuma', color: '#8C5A2E', version: 1 }
  const versions: (string | null)[] = []
  const queryClient = new QueryClient()
  server.use(
    http.get(apiUrl('/tags'), () => HttpResponse.json([tag])),
    http.patch(apiUrl('/tags/:id'), async ({ request }) => {
      const version = request.headers.get('If-Match')
      versions.push(version)
      if (versions.length === 1) {
        tag = { ...tag, name: 'Birinci sunucu adı', color: '#C2486F', version: 2 }
      }
      if (version !== String(tag.version)) {
        return HttpResponse.json({ serverVersion: tag.version }, {
          status: 409,
          headers: { 'Content-Type': 'application/problem+json' },
        })
      }
      tag = { ...tag, ...await request.json() as UpdateTagRequest, version: tag.version + 1 }
      return HttpResponse.json(tag)
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/tags', queryClient)
  await visitor.click(await screen.findByRole('button', { name: 'Okuma düzenle' }))
  const form = within(screen.getByRole('dialog', { name: 'Etiketi düzenle' }))
  const name = form.getByLabelText('Etiket adı')
  await visitor.clear(name)
  await visitor.type(name, 'Taranacak makaleler')
  await visitor.click(form.getByRole('button', { name: 'Kaydet' }))

  expect(await form.findByText('Bu kayıt başka yerde değişti')).toBeVisible()
  expect(await form.findByText('Birinci sunucu adı')).toBeVisible()
  expect(name).toHaveValue('Taranacak makaleler')
  expect(form.getByRole('radio', { name: 'DAB kahve' })).toBeChecked()

  tag = { ...tag, name: 'İkinci sunucu adı', version: 3 }
  await act(() => queryClient.invalidateQueries({ queryKey: queryKeys.tags }))
  expect(await screen.findByText('İkinci sunucu adı')).toBeInTheDocument()
  expect(form.getByText('Birinci sunucu adı')).toBeVisible()
  await visitor.click(form.getByRole('button', { name: 'Benimkini kaydet' }))

  expect(await form.findByText('İkinci sunucu adı')).toBeVisible()
  expect(versions).toEqual(['1', '2'])
  expect(name).toHaveValue('Taranacak makaleler')
  await visitor.click(form.getByRole('button', { name: 'Benimkini kaydet' }))
  expect(await screen.findByText('Taranacak makaleler')).toBeVisible()
  expect(versions).toEqual(['1', '2', '3'])
  expect(tag.color).toBe('#C2486F')
})

test('should_replace_the_tag_draft_when_loading_the_reviewed_server_copy', async () => {
  let tag: Tag = { id: 'tag-reading', name: 'Okuma', color: '#8C5A2E', version: 1 }
  server.use(
    http.get(apiUrl('/tags'), () => HttpResponse.json([tag])),
    http.patch(apiUrl('/tags/:id'), () => {
      tag = { ...tag, name: 'Sunucu adı', color: '#C2486F', version: 2 }
      return HttpResponse.json({ serverVersion: 2 }, {
        status: 409,
        headers: { 'Content-Type': 'application/problem+json' },
      })
    }),
  )

  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/tags')
  await visitor.click(await screen.findByRole('button', { name: 'Okuma düzenle' }))
  const form = within(screen.getByRole('dialog', { name: 'Etiketi düzenle' }))
  await visitor.type(form.getByLabelText('Etiket adı'), ' taslağı')
  await visitor.click(form.getByRole('button', { name: 'Kaydet' }))
  await visitor.click(await form.findByRole('button', { name: 'Sunucudaki hâli yükle' }))

  expect(form.getByLabelText('Etiket adı')).toHaveValue('Sunucu adı')
  expect(form.getByRole('radio', { name: 'Eozin gül' })).toBeChecked()
  expect(form.queryByText('Bu kayıt başka yerde değişti')).toBeNull()
})

test('should_save_sound_preferences_on_this_device_when_changed', async () => {
  window.localStorage.removeItem(SOUND_SETTINGS_STORAGE_KEY)
  const visitor = userEvent.setup()
  disposeApp = renderApp('/settings/sound')

  const soundSelect = await screen.findByLabelText('Odak bitiş sesi')
  expect(soundSelect).toHaveValue('chime')
  expect(screen.getByLabelText(/Ses düzeyi/)).toHaveValue('70')

  await visitor.selectOptions(soundSelect, 'bell')
  await visitor.click(screen.getByLabelText('Akış hatırlatmasında kısa ses çal'))
  expect(readSoundSettings()).toEqual({ completionSound: 'bell', volume: 70, nudgeSound: false })
  expect(screen.getByRole('button', { name: 'Dinle' })).toBeEnabled()

  await visitor.selectOptions(soundSelect, 'off')
  expect(screen.getByRole('button', { name: 'Dinle' })).toBeDisabled()
  expect(readSoundSettings().completionSound).toBe('off')
  window.localStorage.removeItem(SOUND_SETTINGS_STORAGE_KEY)
})

test('should_switchInterfaceToEnglish_when_englishIsPicked', async () => {
  const visitor = userEvent.setup()
  const reload = vi.spyOn(changeLocaleModule, 'changeLocale').mockImplementation((locale) => {
    setLocale(locale)
    return Promise.resolve()
  })
  disposeApp = renderApp('/settings/language')

  const language = await screen.findByLabelText('Dil', { selector: 'select' })
  expect(language).toHaveValue('tr')
  await visitor.selectOptions(language, 'en')
  expect(reload).toHaveBeenCalledWith('en')
  expect(localStorage.getItem(LOCALE_STORAGE_KEY)).toBe('en')

  disposeApp()
  disposeApp = renderApp('/settings/focus')
  expect(await screen.findByRole('heading', { name: 'Settings', level: 1 })).toBeInTheDocument()
  expect(await screen.findByLabelText('Focus length (min)')).toHaveValue(25)
  disposeApp()
  disposeApp = renderApp('/settings/language')
  expect(await screen.findByLabelText('Language', { selector: 'select' })).toHaveValue('en')

  reload.mockRestore()
  setLocale('tr')
  localStorage.removeItem(LOCALE_STORAGE_KEY)
})
