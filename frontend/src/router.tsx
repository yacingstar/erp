import type { ComponentType } from 'react'
import { createBrowserRouter, Navigate } from 'react-router'
import { RequireCompany } from './auth/RequireCompany'
import { RequireSession } from './auth/RequireSession'
import { FullPageSpin } from './components/FullPageSpin'

/**
 * Lazy page: its code (and the antd components only it uses) is a separate file, downloaded the first time the
 * route is opened. So the first download is small (see the build output: one chunk per page).
 */
function page(load: () => Promise<{ default: ComponentType }>) {
  return async () => ({ Component: (await load()).default })
}

/**
 * URLs of the app:
 *   /login            public
 *   /select-company   needs a session
 *   /app/...          needs a session AND a current company (frame: AppLayout)
 */
export const router = createBrowserRouter([
  {
    hydrateFallbackElement: <FullPageSpin />, // shown while the first lazy page loads
    children: [
      { index: true, element: <Navigate to="/app" replace /> },
      { path: 'login', lazy: page(() => import('./pages/LoginPage')) },
      {
        element: <RequireSession />,
        children: [
          { path: 'select-company', lazy: page(() => import('./pages/SelectCompanyPage')) },
          {
            element: <RequireCompany />,
            children: [
              {
                path: 'app',
                lazy: page(() => import('./layout/AppLayout')),
                children: [
                  { index: true, lazy: page(() => import('./pages/DashboardPage')) },
                  { path: 'change-password', lazy: page(() => import('./pages/ChangePasswordPage')) },
                  // areas without a screen yet: /app/sales, /app/stock, ... (a real screen gets its own route)
                  { path: ':area', lazy: page(() => import('./pages/AreaPlaceholderPage')) },
                ],
              },
            ],
          },
        ],
      },
      { path: '*', element: <Navigate to="/app" replace /> },
    ],
  },
])
