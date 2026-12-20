import type { ReactNode } from 'react'
import { Navigate, Outlet, useSearchParams, type RouteObject } from 'react-router'
import { AssistantsPage } from './assistants/AssistantsPage'
import { consentPath, isConsentId } from './assistants/consentLink'
import { ConsentPage } from './assistants/ConsentPage'
import { SessionLoading, useAuth } from './auth/AuthProvider'
import { FocusPage } from './focus/FocusPage'
import { HistoryPage } from './history/HistoryPage'
import { InboxPage } from './inbox/InboxPage'
import { InsightsPage } from './insights/InsightsPage'
import { InvitesPage } from './pages/InvitesPage'
import { LoginPage } from './pages/LoginPage'
import { RegisterPage } from './pages/RegisterPage'
import { AccountSettings } from './settings/AccountSettings'
import { DesktopSection } from './settings/DesktopSection'
import { FocusSettings } from './settings/FocusSettings'
import { RegionSettings } from './settings/RegionSettings'
import { SettingsPage } from './settings/SettingsPage'
import { SoundSection } from './settings/SoundSection'
import { TagsSection } from './settings/TagsSection'
import { AppearanceSettings } from './settings/AppearanceSettings'
import { isNativeApp } from './native'
import { AppShell } from './shell/AppShell'
import { TasksPage } from './tasks/TasksPage'
import { TodayPage } from './today/TodayPage'
import { WeekPage } from './week/WeekPage'

function SessionLayout() {
  const { isLoading } = useAuth()
  return isLoading ? <SessionLoading /> : <Outlet />
}

function LoginRoute() {
  const { user } = useAuth()
  const [params] = useSearchParams()
  if (!user) return <LoginPage />
  const consent = params.get('consent')
  return <Navigate to={isConsentId(consent) ? consentPath(consent) : '/'} replace />
}

function SignedInRoute() {
  const { user } = useAuth()
  return user ? <AppShell /> : <Navigate to="/login" replace />
}

function NativeOnly({ children }: { children: ReactNode }) {
  return isNativeApp() ? children : <Navigate to="/settings" replace />
}

function AdminRoute() {
  const { user } = useAuth()
  return user?.role === 'ADMIN' ? <Outlet /> : <Navigate to="/" replace />
}

export const routes: RouteObject[] = [
  { path: '/register', element: <RegisterPage /> },
  {
    element: <SessionLayout />,
    children: [
      { path: '/login', element: <LoginRoute /> },
      { path: '/oauth/consent', element: <ConsentPage /> },
      {
        element: <SignedInRoute />,
        children: [
          { path: '/', element: <TodayPage /> },
          { path: '/focus', element: <FocusPage /> },
          { path: '/tasks', element: <TasksPage /> },
          { path: '/inbox', element: <InboxPage /> },
          { path: '/history', element: <HistoryPage /> },
          { path: '/week', element: <WeekPage /> },
          { path: '/insights', element: <InsightsPage /> },
          {
            path: '/settings',
            element: <SettingsPage />,
            children: [
              { path: 'focus', element: <FocusSettings /> },
              { path: 'appearance', element: <AppearanceSettings /> },
              { path: 'language', element: <RegionSettings /> },
              { path: 'sound', element: <SoundSection /> },
              { path: 'tags', element: <TagsSection /> },
              { path: 'desktop', element: <NativeOnly><DesktopSection /></NativeOnly> },
              { path: 'assistants', element: <AssistantsPage /> },
              { path: 'account', element: <AccountSettings /> },
              {
                element: <AdminRoute />,
                children: [{ path: 'invites', element: <InvitesPage /> }],
              },
              { path: '*', element: <Navigate to="/settings" replace /> },
            ],
          },
        ],
      },
      { path: '*', element: <Navigate to="/" replace /> },
    ],
  },
]
