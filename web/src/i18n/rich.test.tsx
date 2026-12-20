import { render } from '@testing-library/react'
import { expect, test } from 'vitest'
import { rich } from './rich'

test('should_wrapTaggedParts_when_messageHasTags', () => {
  const { container } = render(
    <p>{rich('Press <b>Connect</b> and run <code>/mcp</code>.', {
      b: (chunk) => <strong>{chunk}</strong>,
      code: (chunk) => <code>{chunk}</code>,
    })}</p>,
  )
  expect(container.innerHTML).toBe('<p>Press <strong>Connect</strong> and run <code>/mcp</code>.</p>')
})
