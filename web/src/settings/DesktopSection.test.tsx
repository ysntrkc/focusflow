import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest'
import { IDLE_THRESHOLD_STORAGE_KEY } from '../desktop/idleSettings'
import { DesktopUpdaterProvider, type DesktopUpdaterState } from '../desktop/useUpdater'
import { resetNativeBridgeCache } from '../native'
import { DesktopSection } from './DesktopSection'

type EventCallback = (event: { payload: unknown }) => void

const mockState = vi.hoisted(() => ({
  invoke: vi.fn<(cmd: string, args?: Record<string, unknown>) => Promise<unknown>>(),
  listeners: new Map<string, Set<EventCallback>>(),
  getVersion: vi.fn<() => Promise<string>>(),
  autostartEnabled: vi.fn<() => Promise<boolean>>(),
  autostartEnable: vi.fn<() => Promise<void>>(),
  autostartDisable: vi.fn<() => Promise<void>>(),
}))

vi.mock('@tauri-apps/api/core', () => ({
  invoke: (cmd: string, args?: Record<string, unknown>) => mockState.invoke(cmd, args),
}))
vi.mock('@tauri-apps/api/event', () => ({
  listen: vi.fn((eventName: string, handler: EventCallback) => {
    let set = mockState.listeners.get(eventName)
    if (!set) {
      set = new Set()
      mockState.listeners.set(eventName, set)
    }
    set.add(handler)
    return Promise.resolve(() => {
      mockState.listeners.get(eventName)?.delete(handler)
    })
  }),
}))
vi.mock('@tauri-apps/api/window', () => ({
  getCurrentWindow: () => ({
    isFocused: () => Promise.resolve(true),
    onFocusChanged: () => Promise.resolve(() => undefined),
  }),
}))
vi.mock('@tauri-apps/api/app', () => ({ getVersion: () => mockState.getVersion() }))
vi.mock('@tauri-apps/plugin-autostart', () => ({
  isEnabled: () => mockState.autostartEnabled(),
  enable: () => mockState.autostartEnable(),
  disable: () => mockState.autostartDisable(),
}))
vi.mock('@tauri-apps/plugin-clipboard-manager', () => ({ writeText: () => Promise.resolve() }))
vi.mock('@tauri-apps/plugin-notification', () => ({
  isPermissionGranted: () => Promise.resolve(true),
  requestPermission: () => Promise.resolve('granted'),
  sendNotification: () => undefined,
}))
vi.mock('@tauri-apps/plugin-opener', () => ({ openUrl: () => Promise.resolve() }))
vi.mock('@tauri-apps/plugin-process', () => ({ relaunch: () => Promise.resolve() }))
vi.mock('@tauri-apps/plugin-updater', () => ({ check: () => Promise.resolve(null) }))

function makeUpdater(overrides: Partial<DesktopUpdaterState> = {}): DesktopUpdaterState {
  return {
    status: 'up-to-date',
    availableUpdate: null,
    progress: null,
    error: null,
    isInstalling: false,
    isTimerActive: false,
    bannerVisible: false,
    dismissBanner: vi.fn(),
    installUpdate: vi.fn().mockResolvedValue(undefined),
    checkNow: vi.fn().mockResolvedValue(undefined),
    ...overrides,
  }
}

beforeEach(() => {
  vi.stubEnv('VITE_NATIVE', 'tauri')
  resetNativeBridgeCache()
  window.localStorage.clear()
  mockState.listeners.clear()
  mockState.invoke.mockReset().mockImplementation((cmd) => {
    if (cmd === 'shortcuts_get') {
      return Promise.resolve({
        toggle: 'CommandOrControl+Alt+Shift+F',
        capture: 'CommandOrControl+Alt+Shift+N',
      })
    }
    if (cmd === 'shortcut_error_get') return Promise.resolve(null)
    return Promise.resolve(undefined)
  })
  mockState.getVersion.mockReset().mockResolvedValue('0.2.0')
  mockState.autostartEnabled.mockReset().mockResolvedValue(false)
  mockState.autostartEnable.mockReset().mockResolvedValue(undefined)
  mockState.autostartDisable.mockReset().mockResolvedValue(undefined)
})

afterEach(() => {
  window.localStorage.clear()
  vi.unstubAllEnvs()
  resetNativeBridgeCache()
})

describe('DesktopSection', () => {
  test('persists idle threshold in localStorage, sends idle_config, and toggles autostart', async () => {
    const visitor = userEvent.setup()
    render(
      <DesktopUpdaterProvider value={makeUpdater()}>
        <DesktopSection />
      </DesktopUpdaterProvider>,
    )

    const select = await screen.findByLabelText('Boşta kalma süresi')
    expect(select).toHaveValue('10')

    await visitor.selectOptions(select, '15')
    expect(window.localStorage.getItem(IDLE_THRESHOLD_STORAGE_KEY)).toBe('15')
    await waitFor(() => {
      expect(mockState.invoke).toHaveBeenCalledWith('idle_config', { thresholdSeconds: 900 })
    })

    await visitor.selectOptions(select, 'off')
    expect(window.localStorage.getItem(IDLE_THRESHOLD_STORAGE_KEY)).toBe('off')
    await waitFor(() => {
      expect(mockState.invoke).toHaveBeenCalledWith('idle_config', { thresholdSeconds: null })
    })

    const autostartSwitch = screen.getByRole('switch', { name: 'Oturum açıldığında başlat' })
    expect(autostartSwitch).not.toBeChecked()
    await visitor.click(autostartSwitch)
    await waitFor(() => {
      expect(mockState.autostartEnable).toHaveBeenCalledTimes(1)
      expect(autostartSwitch).toBeChecked()
    })

    await visitor.click(autostartSwitch)
    await waitFor(() => {
      expect(mockState.autostartDisable).toHaveBeenCalledTimes(1)
      expect(autostartSwitch).not.toBeChecked()
    })

    expect(await screen.findByText(/Sürüm 0\.2\.0/)).toBeVisible()
  })

  test('records valid shortcuts, rejects invalid combos, cancels on Escape, surfaces Rust errors, and resets defaults', async () => {
    let savedPair = {
      toggle: 'CommandOrControl+Alt+Shift+F',
      capture: 'CommandOrControl+Alt+Shift+N',
    }
    mockState.invoke.mockImplementation((cmd, args) => {
      if (cmd === 'shortcuts_get') return Promise.resolve(savedPair)
      if (cmd === 'shortcut_error_get') return Promise.resolve('Kayıtlı başlangıç hatası')
      if (cmd === 'shortcuts_set') {
        if (args?.toggle === 'Control+Alt+K') {
          return Promise.reject(new Error('Bu kısayol başka bir uygulamada kullanılıyor'))
        }
        savedPair = {
          toggle: String(args?.toggle),
          capture: String(args?.capture),
        }
        return Promise.resolve(undefined)
      }
      return Promise.resolve(undefined)
    })

    const visitor = userEvent.setup()
    render(
      <DesktopUpdaterProvider value={makeUpdater()}>
        <DesktopSection />
      </DesktopUpdaterProvider>,
    )

    // Stored startup shortcut error is shown.
    expect(await screen.findByText(/Kayıtlı başlangıç hatası/)).toBeVisible()

    // Start recording toggle shortcut -> press invalid combo (< 2 modifiers).
    const changeButtons = screen.getAllByRole('button', { name: 'Değiştir' })
    await visitor.click(changeButtons[0]!)
    expect(screen.getByText(/Yeni tuş kombinasyonuna bas/i)).toBeVisible()

    fireEvent.keyDown(window, { code: 'KeyA', key: 'a', ctrlKey: true })
    expect(
      await screen.findByText(/En az iki farklı değiştirici tuş ve bir harf, rakam veya F1–F12 seç/i),
    ).toBeVisible()

    // Escape cancels recording.
    fireEvent.keyDown(window, { code: 'Escape', key: 'Escape' })
    expect(screen.queryByText(/Yeni tuş kombinasyonuna bas/i)).toBeNull()

    // Record a combo rejected by Rust -> shows Turkish Rust error.
    await visitor.click(screen.getAllByRole('button', { name: 'Değiştir' })[0]!)
    fireEvent.keyDown(window, { code: 'KeyK', key: 'k', ctrlKey: true, altKey: true })
    expect(
      await screen.findByText(/Bu kısayol başka bir uygulamada kullanılıyor/),
    ).toBeVisible()

    // Record a valid combo accepted by Rust -> calls shortcuts_set.
    await visitor.click(screen.getAllByRole('button', { name: 'Değiştir' })[0]!)
    fireEvent.keyDown(window, { code: 'F8', key: 'F8', ctrlKey: true, shiftKey: true })
    await waitFor(() => {
      expect(mockState.invoke).toHaveBeenCalledWith('shortcuts_set', {
        toggle: 'Control+Shift+F8',
        capture: 'CommandOrControl+Alt+Shift+N',
      })
    })

    // Reset to defaults.
    await visitor.click(screen.getByRole('button', { name: 'Varsayılana dön' }))
    await waitFor(() => {
      expect(mockState.invoke).toHaveBeenCalledWith('shortcuts_set', {
        toggle: 'CommandOrControl+Alt+Shift+F',
        capture: 'CommandOrControl+Alt+Shift+N',
      })
    })
  })

  test('renders update available line, check-error one-liner, and install-error with GitHub fallback', async () => {
    const installUpdate = vi.fn().mockResolvedValue(undefined)
    const { rerender } = render(
      <DesktopUpdaterProvider
        value={makeUpdater({
          status: 'available',
          availableUpdate: { version: '0.3.0', body: null, date: null },
          isTimerActive: true,
          installUpdate,
        })}
      >
        <DesktopSection />
      </DesktopUpdaterProvider>,
    )

    expect(await screen.findByText(/Sürüm 0\.3\.0 hazır/)).toBeVisible()
    expect(screen.getByRole('button', { name: 'Yükle ve yeniden başlat' })).toBeDisabled()
    expect(screen.getByText(/Zamanlayıcı çalışırken veya duraklatılmışken/i)).toBeVisible()

    rerender(
      <DesktopUpdaterProvider
        value={makeUpdater({
          status: 'check-error',
          error: 'Sunucuya ulaşılamadı',
        })}
      >
        <DesktopSection />
      </DesktopUpdaterProvider>,
    )
    expect(screen.getByText(/Güncelleme kontrol edilemedi/i)).toBeVisible()

    rerender(
      <DesktopUpdaterProvider
        value={makeUpdater({
          status: 'install-error',
          availableUpdate: { version: '0.3.0', body: null, date: null },
          error: 'Bozuk paket',
        })}
      >
        <DesktopSection />
      </DesktopUpdaterProvider>,
    )
    expect(screen.getByText(/Bozuk paket/)).toBeVisible()
    expect(
      screen.getByText(/Yükleyiciyi GitHub sürüm sayfasından indirebilirsin/),
    ).toBeVisible()
  })
})
