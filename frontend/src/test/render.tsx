import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render } from '@testing-library/react'
import type { ReactElement } from 'react'
import { createMemoryRouter, MemoryRouter, RouterProvider } from 'react-router'
import { vi } from 'vitest'
import type { Me } from '../api/auth'
import { ME_KEY } from '../auth/session'
import { changeLanguage, type Language } from '../i18n'
import { LocaleProvider } from '../i18n/LocaleProvider'

/** A logged-in owner of one company (all the permissions the master-data screens look at). */
export function makeMe(permissions: string[], language: Language = 'fr'): Me {
  return {
    user: {
      id: 1,
      fullName: 'Propriétaire Démo',
      phone: '+213550000001',
      email: null,
      language,
      owner: false,
      mustChangePassword: false,
    },
    tenant: { id: 10, name: 'Démo Grossiste', subscriptionEndsOn: '2027-12-31' },
    currentCompany: { id: 9, legalName: 'Démo Grossiste SARL', tradeName: null, currency: 'DZD' },
    companies: [{ id: 9, legalName: 'Démo Grossiste SARL', tradeName: null, currency: 'DZD' }],
    depots: [{ id: 7, code: 'PRIN', name: 'Dépôt principal' }],
    permissions,
  }
}

export const EDITOR = ['masterdata.view', 'masterdata.edit', 'masterdata.prices.edit', 'platform.settings.edit']
export const VIEWER = ['masterdata.view']

/**
 * Renders a screen the way the app does: data cache with a logged-in user already in it (`me`), the language
 * (and antd locale / direction) and a router. Returns what testing-library returns.
 */
export async function renderScreen(ui: ReactElement, options: { permissions?: string[]; language?: Language } = {}) {
  const language = options.language ?? 'fr'
  await changeLanguage(language)
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  queryClient.setQueryData(ME_KEY, makeMe(options.permissions ?? EDITOR, language))
  return {
    queryClient,
    ...render(
      <QueryClientProvider client={queryClient}>
        <LocaleProvider>
          <MemoryRouter>{ui}</MemoryRouter>
        </LocaleProvider>
      </QueryClientProvider>,
    ),
  }
}

/**
 * Like renderScreen, but with a DATA router (createMemoryRouter): needed by pages that block leaving with unsaved
 * changes (useBlocker), and to check navigations. `routes`: path → element; the app starts at `url`.
 * Returns also `router` (router.state.location.pathname = where the page went).
 */
export async function renderRoutes(
  routes: Record<string, ReactElement>,
  url: string,
  options: { permissions?: string[]; language?: Language; me?: (me: Me) => Me } = {},
) {
  const language = options.language ?? 'fr'
  await changeLanguage(language)
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const me = makeMe(options.permissions ?? EDITOR, language)
  // `me`: change the logged-in user (several depots...)
  queryClient.setQueryData(ME_KEY, options.me ? options.me(me) : me)
  const router = createMemoryRouter(
    Object.entries(routes).map(([path, element]) => ({ path, element })),
    { initialEntries: [url] },
  )
  return {
    queryClient,
    router,
    ...render(
      <QueryClientProvider client={queryClient}>
        <LocaleProvider>
          <RouterProvider router={router} />
        </LocaleProvider>
      </QueryClientProvider>,
    ),
  }
}

export interface FakeCall {
  method: string
  url: string
  body: unknown
}

/**
 * Replaces fetch with a fake backend. `handler(method, url, body)` answers with `[status, json]` (or a Response).
 * The CSRF token request is answered by itself. Returns the list of calls (without the CSRF one).
 */
export function fakeBackend(handler: (method: string, url: string, body: unknown) => [number, unknown] | Response) {
  const calls: FakeCall[] = []
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string, init: RequestInit = {}) => {
      if (url === '/api/auth/csrf') return jsonResponse(200, { headerName: 'X-XSRF-TOKEN', token: 'test-token' })
      const body = typeof init.body === 'string' ? (JSON.parse(init.body) as unknown) : init.body
      const call = { method: init.method ?? 'GET', url, body }
      calls.push(call)
      const answer = handler(call.method, url, body)
      return answer instanceof Response ? answer : jsonResponse(answer[0], answer[1])
    }),
  )
  return calls
}

export function jsonResponse(status: number, body: unknown): Response {
  return new Response(status === 204 ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}
