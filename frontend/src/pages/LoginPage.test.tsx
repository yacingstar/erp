import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ME_KEY } from '../auth/session'
import { changeLanguage } from '../i18n'
import ar from '../i18n/ar.json'
import { LocaleProvider } from '../i18n/LocaleProvider'
import LoginPage from './LoginPage'

function json(status: number, body: unknown, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json', ...headers } })
}

afterEach(() => {
  vi.unstubAllGlobals()
  cleanup()
})

/** The login page of an anonymous visitor; every POST /api/auth/login answers 429 (the backend rate limit). */
async function renderLimitedLogin(language: 'fr' | 'ar') {
  await changeLanguage(language)
  const login = vi.fn()
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string, init: RequestInit = {}) => {
      if (url === '/api/auth/csrf') return json(200, { headerName: 'X-XSRF-TOKEN', token: 't' })
      if (url === '/api/auth/me') return json(401, { code: 'UNAUTHENTICATED' })
      if (url === '/api/auth/login' && init.method === 'POST') {
        login()
        return json(429, { code: 'TOO_MANY_ATTEMPTS', message: 'x', details: { retryAfterSeconds: 240, retryAfterMinutes: 4 } },
          { 'Retry-After': '240' })
      }
      return json(404, { code: 'NOT_FOUND' })
    }),
  )
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  queryClient.setQueryData(ME_KEY, null)
  render(
    <QueryClientProvider client={queryClient}>
      <LocaleProvider>
        <MemoryRouter initialEntries={['/login']}>
          <LoginPage />
        </MemoryRouter>
      </LocaleProvider>
    </QueryClientProvider>,
  )
  const fields = await screen.findAllByRole('textbox', {}, { timeout: 5000 })
  fireEvent.change(fields[0], { target: { value: '0550000002' } })
  fireEvent.change(document.querySelector('input[type="password"]') as Element, { target: { value: 'wrong' } })
  await act(async () => {
    fireEvent.click(document.querySelector('button[type="submit"]') as Element)
  })
  return login
}

describe('login rate limit (429 TOO_MANY_ATTEMPTS)', () => {
  it('shows how long to wait, in French', async () => {
    const login = await renderLimitedLogin('fr')
    expect(
      await screen.findByText(
        'Trop de tentatives de connexion depuis cet appareil ou pour cet identifiant. Réessayez dans 4 min.',
        {},
        { timeout: 5000 },
      ),
    ).toBeTruthy()
    expect(login).toHaveBeenCalledTimes(1)
  }, 60_000) // the first render loads antd in the simulated browser: slow

  it('and in Arabic', async () => {
    await renderLimitedLogin('ar')
    expect(
      await screen.findByText(ar.errors.TOO_MANY_ATTEMPTS.replace('{{retryAfterMinutes}}', '4'), {}, { timeout: 5000 }),
    ).toBeTruthy()
  }, 60_000)
})
