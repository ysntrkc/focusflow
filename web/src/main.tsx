import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { createBrowserRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { AuthProvider } from './auth/AuthProvider'
import { reloadOnLocaleChange } from './i18n'
import { isNativeApp } from './native'
import { routes } from './routes'
import { initTheme } from './theme/theme'
import './index.css'

const root = document.getElementById('root')
if (!root) throw new Error('FocusFlow kök öğesi bulunamadı.')

initTheme({ nativeWindow: isNativeApp() })
reloadOnLocaleChange()

const router = createBrowserRouter(routes)
const queryClient = new QueryClient()

createRoot(root).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <RouterProvider router={router} />
      </AuthProvider>
    </QueryClientProvider>
  </StrictMode>,
)

if (import.meta.env.PROD && !isNativeApp() && 'serviceWorker' in navigator) {
  window.addEventListener('load', () => {
    void navigator.serviceWorker.register('/sw.js').catch(() => undefined)
  })
}
