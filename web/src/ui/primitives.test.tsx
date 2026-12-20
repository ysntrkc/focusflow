import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { afterEach, expect, test } from 'vitest'
import { Card } from './Card'
import { Kbd } from './Kbd'
import { PageHeader } from './PageHeader'
import { ProgressRing } from './ProgressRing'
import { Switch } from './Switch'

afterEach(cleanup)

function SwitchHarness() {
  const [on, setOn] = useState(false)
  return <Switch aria-label="Hareketi azalt" checked={on} onCheckedChange={setOn} />
}

test('should_toggle_aria_checked_when_switch_is_clicked_or_pressed_with_space', async () => {
  const user = userEvent.setup()
  render(<SwitchHarness />)
  const control = screen.getByRole('switch', { name: 'Hareketi azalt' })
  expect(control).toHaveAttribute('aria-checked', 'false')

  await user.click(control)
  expect(control).toHaveAttribute('aria-checked', 'true')

  await user.keyboard(' ')
  expect(control).toHaveAttribute('aria-checked', 'false')
})

test('should_not_toggle_when_switch_is_disabled', async () => {
  const user = userEvent.setup()
  let calls = 0
  render(<Switch aria-label="Açılışta başlat" checked={false} disabled onCheckedChange={() => calls++} />)
  await user.click(screen.getByRole('switch', { name: 'Açılışta başlat' }))
  expect(calls).toBe(0)
})

test('should_render_title_meta_and_actions_when_page_header_has_them', () => {
  render(<PageHeader title="Bugün" meta="20 Aralık Pazar · 4 görev" actions={<button type="button">Görev seç</button>} />)
  expect(screen.getByRole('heading', { level: 1, name: 'Bugün' })).toBeInTheDocument()
  expect(screen.getByText('20 Aralık Pazar · 4 görev')).toBeInTheDocument()
  expect(screen.getByRole('button', { name: 'Görev seç' })).toBeInTheDocument()
})

test('should_expose_progress_when_ring_has_label_and_clamp_value_to_range', () => {
  const { rerender } = render(<ProgressRing value={0.37} size={100} label="Kalan süre" />)
  expect(screen.getByRole('progressbar', { name: 'Kalan süre' })).toHaveAttribute('aria-valuenow', '37')

  rerender(<ProgressRing value={1.8} size={100} label="Kalan süre" />)
  expect(screen.getByRole('progressbar', { name: 'Kalan süre' })).toHaveAttribute('aria-valuenow', '100')

  rerender(<ProgressRing value={Number.NaN} size={100} label="Kalan süre" />)
  expect(screen.getByRole('progressbar', { name: 'Kalan süre' })).toHaveAttribute('aria-valuenow', '0')
})

test('should_stay_out_of_accessibility_tree_when_ring_has_no_label', () => {
  render(
    <ProgressRing value={0.5} size={40}>
      <span>31:24</span>
    </ProgressRing>,
  )
  expect(screen.queryByRole('progressbar')).not.toBeInTheDocument()
  expect(screen.getByText('31:24')).toBeInTheDocument()
})

test('should_render_card_as_requested_element_and_keyboard_label_as_kbd', () => {
  render(
    <Card as="section" aria-label="Şimdi">
      <Kbd>N</Kbd>
    </Card>,
  )
  expect(screen.getByRole('region', { name: 'Şimdi' }).tagName).toBe('SECTION')
  expect(screen.getByText('N').tagName).toBe('KBD')
})
