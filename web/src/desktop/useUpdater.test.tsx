import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest'
import type { TimerStatus } from '../api/timer'
import { resetNativeBridgeCache } from '../native'
import { UpdateBanner } from './UpdateBanner'
import { DesktopUpdaterProvider, UPDATE_CHECK_INTERVAL_MS, useUpdater } from './useUpdater'

const mockState = vi.hoisted(() => ({
  checkForUpdate: vi.fn<() => Promise<unknown>>(),
  relaunch: vi.fn<() => Promise<void>>(),
}))

vi.mock('@tauri-apps/api/core', () => ({ invoke: vi.fn().mockResolvedValue(undefined) }))
vi.mock('@tauri-apps/api/event', () => ({ listen: vi.fn().mockResolvedValue(() => undefined) }))
vi.mock('@tauri-apps/api/window', () => ({
  getCurrentWindow: () => ({
    isFocused: () => Promise.resolve(true),
    onFocusChanged: () => Promise.resolve(() => undefined),
  }),
}))
vi.mock('@tauri-apps/api/app', () => ({ getVersion: () => Promise.resolve('0.2.0') }))
vi.mock('@tauri-apps/plugin-autostart', () => ({
  isEnabled: () => Promise.resolve(false),
  enable: () => Promise.resolve(),
  disable: () => Promise.resolve(),
}))
vi.mock('@tauri-apps/plugin-clipboard-manager', () => ({ writeText: () => Promise.resolve() }))
vi.mock('@tauri-apps/plugin-notification', () => ({
  isPermissionGranted: () => Promise.resolve(true),
  requestPermission: () => Promise.resolve('granted'),
  sendNotification: () => undefined,
}))
vi.mock('@tauri-apps/plugin-opener', () => ({ openUrl: () => Promise.resolve() }))
vi.mock('@tauri-apps/plugin-process', () => ({
  relaunch: () => mockState.relaunch(),
}))
vi.mock('@tauri-apps/plugin-updater', () => ({
  check: () => mockState.checkForUpdate(),
}))

beforeEach(() => {
  vi.stubEnv('VITE_NATIVE', 'tauri')
  resetNativeBridgeCache()
  mockState.checkForUpdate.mockReset().mockResolvedValue(null)
  mockState.relaunch.mockReset().mockResolvedValue(undefined)
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllEnvs()
  resetNativeBridgeCache()
})

function Harness({
  timerStatus,
  setStartBlocked,
}: {
  timerStatus: TimerStatus
  setStartBlocked: (blocked: boolean) => void
}) {
  const updater = useUpdater({ timerStatus, setStartBlocked })
  return (
    <DesktopUpdaterProvider value={updater}>
      <div data-testid="status">{updater.status}</div>
      <div data-testid="installing">{String(updater.isInstalling)}</div>
      <div data-testid="error">{updater.error ?? ''}</div>
      <UpdateBanner />
    </DesktopUpdaterProvider>
  )
}

describe('useUpdater & UpdateBanner', () => {
  test('checks at launch and every 6 hours, showing a quiet one-time banner for an available update', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
    mockState.checkForUpdate.mockResolvedValue({
      version: '0.3.0',
      body: 'Notlar',
      date: null,
      download: vi.fn().mockResolvedValue(undefined),
      install: vi.fn().mockResolvedValue(undefined),
      close: vi.fn().mockResolvedValue(undefined),
    })

    const setStartBlocked = vi.fn()
    render(<Harness timerStatus="IDLE" setStartBlocked={setStartBlocked} />)

    await waitFor(() => {
      expect(mockState.checkForUpdate).toHaveBeenCalledTimes(1)
    })
    expect(screen.getByText(/Sürüm 0\.3\.0 hazır/)).toBeVisible()

    // Dismiss the banner -> stays dismissed even after the 6h re-check sees the same version.
    const dismissButton = screen.getByRole('button', { name: 'Güncelleme bildirimini kapat' })
    act(() => {
      dismissButton.click()
    })
    expect(screen.queryByText(/Sürüm 0\.3\.0 hazır/)).toBeNull()

    await act(async () => {
      await vi.advanceTimersByTimeAsync(UPDATE_CHECK_INTERVAL_MS)
    })
    expect(mockState.checkForUpdate).toHaveBeenCalledTimes(2)
    expect(screen.queryByText(/Sürüm 0\.3\.0 hazır/)).toBeNull()
  })

  test('disables install while RUNNING or PAUSED and re-checks timer state after download', async () => {
    let resolveDownload!: () => void
    const download = vi.fn(
      () =>
        new Promise<void>((resolve) => {
          resolveDownload = resolve
        }),
    )
    const install = vi.fn().mockResolvedValue(undefined)
    mockState.checkForUpdate.mockResolvedValue({
      version: '0.3.0',
      body: null,
      date: null,
      download,
      install,
      close: vi.fn().mockResolvedValue(undefined),
    })

    const setStartBlocked = vi.fn()
    const visitor = userEvent.setup()
    const { rerender } = render(<Harness timerStatus="RUNNING" setStartBlocked={setStartBlocked} />)

    const button = await screen.findByRole('button', { name: 'Yükle ve yeniden başlat' })
    expect(button).toBeDisabled()
    expect(screen.getByText(/Zamanlayıcı çalışırken veya duraklatılmışken/i)).toBeVisible()

    rerender(<Harness timerStatus="PAUSED" setStartBlocked={setStartBlocked} />)
    expect(screen.getByRole('button', { name: 'Yükle ve yeniden başlat' })).toBeDisabled()

    // Once IDLE, install can start; START is blocked while installing.
    rerender(<Harness timerStatus="IDLE" setStartBlocked={setStartBlocked} />)
    await visitor.click(screen.getByRole('button', { name: 'Yükle ve yeniden başlat' }))

    await waitFor(() => {
      expect(download).toHaveBeenCalledTimes(1)
      expect(setStartBlocked).toHaveBeenCalledWith(true)
      expect(screen.getByTestId('installing')).toHaveTextContent('true')
    })

    // Simulate another device starting the timer while the download is in progress!
    rerender(<Harness timerStatus="RUNNING" setStartBlocked={setStartBlocked} />)

    await act(async () => {
      resolveDownload()
      await Promise.resolve()
      await Promise.resolve()
    })

    await waitFor(() => {
      expect(install).not.toHaveBeenCalled()
      expect(mockState.relaunch).not.toHaveBeenCalled()
      expect(setStartBlocked).toHaveBeenLastCalledWith(false)
      expect(screen.getByTestId('status')).toHaveTextContent('available')
    })

    // When timer returns to IDLE, retrying installs and relaunches.
    rerender(<Harness timerStatus="IDLE" setStartBlocked={setStartBlocked} />)
    await visitor.click(screen.getByRole('button', { name: 'Yükle ve yeniden başlat' }))

    await waitFor(() => {
      expect(install).toHaveBeenCalledTimes(1)
      expect(mockState.relaunch).toHaveBeenCalledTimes(1)
    })
  })

  test('shows error and manual GitHub fallback on failed install, and stays quiet on failed check', async () => {
    mockState.checkForUpdate.mockRejectedValueOnce(new Error('Ağ hatası'))
    const setStartBlocked = vi.fn()
    const { unmount } = render(<Harness timerStatus="IDLE" setStartBlocked={setStartBlocked} />)

    await waitFor(() => {
      expect(screen.getByTestId('status')).toHaveTextContent('check-error')
    })
    expect(screen.queryByRole('button', { name: 'Yükle ve yeniden başlat' })).toBeNull()
    unmount()

    // Failed install surfaces the error + manual GitHub release path.
    mockState.checkForUpdate.mockResolvedValueOnce({
      version: '0.3.0',
      body: null,
      date: null,
      download: vi.fn().mockRejectedValue(new Error('İmza doğrulanamadı')),
      install: vi.fn(),
      close: vi.fn().mockResolvedValue(undefined),
    })

    const visitor = userEvent.setup()
    render(<Harness timerStatus="IDLE" setStartBlocked={setStartBlocked} />)

    await visitor.click(await screen.findByRole('button', { name: 'Yükle ve yeniden başlat' }))

    const alert = await screen.findByRole('alert')
    expect(within(alert).getByText(/İmza doğrulanamadı/)).toBeVisible()
    expect(
      within(alert).getByText(/Yükleyiciyi GitHub sürüm sayfasından indirebilirsin/),
    ).toBeVisible()
    expect(setStartBlocked).toHaveBeenLastCalledWith(false)
  })
})
