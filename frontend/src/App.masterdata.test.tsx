import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { Me } from './api/auth'

function makeMe(permissions: string[]): Me {
  return {
    user: { id: 3, fullName: 'Gérant Démo', phone: '+213550000003', email: null, language: 'fr', owner: false, mustChangePassword: false },
    tenant: { id: 10, name: 'Démo Grossiste', subscriptionEndsOn: '2027-12-31' },
    currentCompany: { id: 9, legalName: 'Démo Grossiste SARL', tradeName: null, currency: 'DZD' },
    companies: [{ id: 9, legalName: 'Démo Grossiste SARL', tradeName: null, currency: 'DZD' }],
    depots: [{ id: 7, code: 'PRIN', name: 'Dépôt principal' }],
    permissions,
  }
}

const product = {
  id: 1,
  code: 'RIZ5',
  barcode: null,
  nameFr: 'Riz 5 kg',
  nameAr: 'أرز 5 كغ',
  familyId: null,
  familyName: 'Épicerie',
  baseUnitId: 1,
  baseUnitCode: 'PCS',
  taxRateId: 1,
  taxRate: 9,
  active: true,
}

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

afterEach(() => {
  cleanup() // unmount the previous app (no automatic cleanup here)
  vi.unstubAllGlobals()
  vi.resetModules()
})

/** The whole SPA at a URL, with a fake backend: `me` is who answers /api/auth/me (null = not logged in). */
async function openApp(url: string, getMe: () => Me | null, onLogin?: (body: unknown) => void) {
  const calls: { method: string; url: string; body?: unknown }[] = []
  vi.stubGlobal(
    'fetch',
    vi.fn(async (path: string, init: RequestInit = {}) => {
      const method = init.method ?? 'GET'
      const body = typeof init.body === 'string' ? (JSON.parse(init.body) as unknown) : undefined
      calls.push({ method, url: path, body })
      if (path === '/api/auth/csrf') return json(200, { headerName: 'X-XSRF-TOKEN', token: 't' })
      if (path === '/api/auth/me') {
        const me = getMe()
        return me ? json(200, me) : json(401, { code: 'UNAUTHENTICATED' })
      }
      if (path === '/api/auth/login') {
        onLogin?.(body)
        return json(200, getMe())
      }
      if (path.startsWith('/api/masterdata/products?')) {
        return json(200, { items: [product], page: 0, size: 50, totalItems: 1, totalPages: 1 })
      }
      if (path.startsWith('/api/masterdata/')) return json(200, [])
      return json(404, { code: 'NOT_FOUND' })
    }),
  )
  window.history.pushState({}, '', url)
  vi.resetModules() // a new router that reads this URL
  const { default: App } = await import('./App')
  render(<App />)
  return calls
}

describe('master data in the app', () => {
  it('after login the user goes back to the /app page first asked, and the menu has the sub-entries', async () => {
    let loggedIn = false
    let loginBody: unknown
    const calls = await openApp(
      '/app/masterdata/products',
      () => (loggedIn ? makeMe(['masterdata.view', 'masterdata.edit', 'platform.settings.edit']) : null),
      (body) => {
        loginBody = body
        loggedIn = true
      },
    )

    // not logged in: sent to the login page
    const loginField = await screen.findByLabelText('Téléphone ou e-mail', {}, { timeout: 10_000 })
    expect(window.location.pathname).toBe('/login')

    fireEvent.change(loginField, { target: { value: '0550000003' } })
    fireEvent.change(screen.getByLabelText('Mot de passe'), { target: { value: 'secret-123' } })
    await act(async () => {
      fireEvent.click(screen.getByRole('button', { name: 'Se connecter' }))
    })

    // ... and back to the products list, not the dashboard
    expect(await screen.findByText('Riz 5 kg', {}, { timeout: 15_000 })).toBeTruthy()
    expect(window.location.pathname).toBe('/app/masterdata/products')
    expect(loginBody).toMatchObject({ login: '0550000003', language: 'fr' }) // the login page language is sent

    // menu: "Données de base" is open with its screens; Paramètres is a folder too
    for (const label of ['Produits', 'Familles', 'Clients', 'Fournisseurs', 'Référentiels']) {
      expect(screen.getAllByText(label).length).toBeGreaterThan(0)
    }
    expect(screen.getByText('Paramètres')).toBeTruthy()
    expect(calls.some((call) => call.url.startsWith('/api/masterdata/products?status=active&page=0&size=50'))).toBe(true)
  }, 90_000)

  it('typing the URL of a screen without permission shows "Accès refusé"; the menu has no Données de base', async () => {
    await openApp('/app/masterdata/products', () => makeMe(['sales.view']))
    expect(await screen.findByText('Accès refusé', {}, { timeout: 15_000 })).toBeTruthy()
    expect(screen.queryByText('Données de base')).toBeNull()
    expect(screen.queryByText('Riz 5 kg')).toBeNull()
  }, 90_000)

  it('/app/masterdata opens on the first screen the user may see', async () => {
    await openApp('/app/masterdata', () => makeMe(['masterdata.view']))
    expect(await screen.findByText('Riz 5 kg', {}, { timeout: 15_000 })).toBeTruthy()
    expect(window.location.pathname).toBe('/app/masterdata/products')
  }, 90_000)
})
