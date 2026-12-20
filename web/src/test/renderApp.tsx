import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render } from '@testing-library/react'
import { StrictMode } from 'react'
import { createBrowserRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { setAccessToken } from '../api/client'
import { AuthProvider } from '../auth/AuthProvider'
import { cancelCaptureQueueFlushes } from '../capture/captureQueue'
import { resetNativeBridgeCache } from '../native'
import { resetShortcutErrorMonitor } from '../native/shortcutError'
import { routes } from '../routes'
import { resetClockOffset } from '../timer/clock'
import { cancelOfflineTimerSyncs } from '../timer/offline'
import { resetRunNotificationState } from '../runs/runNotifications'
import { resetNotificationPermissionPrompt } from '../timer/sound'

export function renderApp(path: string, queryClient = new QueryClient()) {
  window.history.replaceState(null, '', path)
  const router = createBrowserRouter(routes)
  render(
    <StrictMode>
      <QueryClientProvider client={queryClient}>
        <AuthProvider>
          <RouterProvider router={router} />
        </AuthProvider>
      </QueryClientProvider>
    </StrictMode>,
  )

  return () => {
    cancelCaptureQueueFlushes()
    cancelOfflineTimerSyncs()
    resetClockOffset()
    resetNotificationPermissionPrompt()
    resetRunNotificationState()
    resetShortcutErrorMonitor()
    resetNativeBridgeCache()
    cleanup()
    router.dispose()
    queryClient.clear()
    setAccessToken(null)
    window.history.replaceState(null, '', '/')
  }
}
