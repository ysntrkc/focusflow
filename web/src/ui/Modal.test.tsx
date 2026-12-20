import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { afterEach, expect, test, vi } from 'vitest'
import { Dialog } from './Dialog'
import { Sheet } from './Sheet'

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

function SheetHarness() {
  const [open, setOpen] = useState(false)
  return (
    <div>
      <button type="button" onClick={() => setOpen(true)}>
        Sayfayı aç
      </button>
      <button type="button">Arka plan düğmesi</button>

      <Sheet open={open} title="Görevi düzenle" onClose={() => setOpen(false)}>
        <label htmlFor="sheet-field">Başlık</label>
        <input id="sheet-field" type="text" />
        <button type="button">Kaydet</button>
      </Sheet>
    </div>
  )
}

function DialogHarness() {
  const [open, setOpen] = useState(false)
  return (
    <div>
      <button type="button" onClick={() => setOpen(true)}>
        İletişim kutusunu aç
      </button>
      <button type="button">Arka plan düğmesi</button>

      <Dialog open={open} title="Hızlı ekle" onClose={() => setOpen(false)}>
        <label htmlFor="dialog-field">Başlık</label>
        <input id="dialog-field" type="text" />
        <button type="button">Ekle</button>
      </Dialog>
    </div>
  )
}

test('Sheet uses native modal dialog, moves initial focus inside, traps Tab, and restores opener focus on close (#12)', async () => {
  const showModalSpy = vi.spyOn(HTMLDialogElement.prototype, 'showModal')
  const visitor = userEvent.setup()

  render(<SheetHarness />)

  const opener = screen.getByRole('button', { name: 'Sayfayı aç' })
  const backgroundButton = screen.getByRole('button', { name: 'Arka plan düğmesi' })

  await visitor.click(opener)

  const dialog = screen.getByRole('dialog', { name: 'Görevi düzenle' })
  expect(dialog.tagName).toBe('DIALOG')
  expect(showModalSpy).toHaveBeenCalledTimes(1)
  expect((dialog as HTMLDialogElement).open).toBe(true)

  const closeButton = screen.getByRole('button', { name: 'Kapat' })
  const input = screen.getByLabelText('Başlık')
  const saveButton = screen.getByRole('button', { name: 'Kaydet' })

  // Initial focus moves inside the sheet onto the first body control.
  expect(input).toHaveFocus()

  // Tab cycles strictly within the sheet and never escapes to background controls.
  await visitor.tab()
  expect(saveButton).toHaveFocus()
  await visitor.tab()
  expect(closeButton).toHaveFocus()
  await visitor.tab()
  expect(input).toHaveFocus()
  expect(backgroundButton).not.toHaveFocus()

  // Shift+Tab wraps backwards inside the sheet.
  await visitor.tab({ shift: true })
  expect(closeButton).toHaveFocus()
  await visitor.tab({ shift: true })
  expect(saveButton).toHaveFocus()

  // Escape closes the sheet and restores focus to the opener.
  await visitor.keyboard('{Escape}')
  expect(screen.queryByRole('dialog')).toBeNull()
  expect(opener).toHaveFocus()
})

test('Dialog uses native modal dialog, moves initial focus inside, traps Tab, and restores opener focus on close (#12)', async () => {
  const showModalSpy = vi.spyOn(HTMLDialogElement.prototype, 'showModal')
  const visitor = userEvent.setup()

  render(<DialogHarness />)

  const opener = screen.getByRole('button', { name: 'İletişim kutusunu aç' })
  const backgroundButton = screen.getByRole('button', { name: 'Arka plan düğmesi' })

  await visitor.click(opener)

  const dialog = screen.getByRole('dialog', { name: 'Hızlı ekle' })
  expect(dialog.tagName).toBe('DIALOG')
  expect(showModalSpy).toHaveBeenCalledTimes(1)
  expect((dialog as HTMLDialogElement).open).toBe(true)

  const closeButton = screen.getByRole('button', { name: 'Kapat' })
  const input = screen.getByLabelText('Başlık')
  const addButton = screen.getByRole('button', { name: 'Ekle' })

  expect(input).toHaveFocus()

  await visitor.tab()
  expect(addButton).toHaveFocus()
  await visitor.tab()
  expect(closeButton).toHaveFocus()
  await visitor.tab()
  expect(input).toHaveFocus()
  expect(backgroundButton).not.toHaveFocus()

  await visitor.tab({ shift: true })
  expect(closeButton).toHaveFocus()
  await visitor.tab({ shift: true })
  expect(addButton).toHaveFocus()

  await visitor.keyboard('{Escape}')
  expect(screen.queryByRole('dialog')).toBeNull()
  expect(opener).toHaveFocus()
})
