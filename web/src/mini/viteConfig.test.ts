// @vitest-environment node
import { describe, expect, test } from 'vitest'
import { createViteConfig } from '../../vite.config'

describe('vite.config multi-page build gating', () => {
  test('omits mini.html entry for the PWA build when VITE_NATIVE is not tauri', () => {
    const config = createViteConfig({})
    expect(config.build?.rollupOptions?.input).toBeUndefined()
  })

  test('includes both main and mini HTML entries when VITE_NATIVE is tauri', () => {
    const config = createViteConfig({ VITE_NATIVE: 'tauri' })
    const input = config.build?.rollupOptions?.input as Record<string, string> | undefined
    expect(input).toBeDefined()
    expect(input?.main).toMatch(/index\.html$/)
    expect(input?.mini).toMatch(/mini\.html$/)
  })
})
