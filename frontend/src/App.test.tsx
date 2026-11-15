import { act, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { Me } from './api/auth'

/** A cashier with one company (selected automatically at login by the backend). */
const cashier: Me = {
  user: { id: 3, fullName: 'Caissier Démo', phone: '+213550000002', email: null, language: 'fr', owner: false, mustChangePassword: false },
  tenant: { id: 10, name: 'Démo Grossiste', subscriptionEndsOn: '2027-12-31' },
  currentCompany: { id: 9, legalName: 'Démo Grossiste SARL', tradeName: null, currency: 'DZD' },
  companies: [{ id: 9, legalName: 'Démo Grossiste SARL', tradeName: null, currency: 'DZD' }],
  depots: [{ id: 7, code: 'PRIN', name: 'Dépôt principal' }],
  permissions: ['masterdata.view', 'sales.view', 'sales.counter', 'stock.view', 'payments.view'],
}

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

afterEach(() => vi.unstubAllGlobals())

describe('the app', () => {
  it('sends an anonymous visitor to the login page, then to the dashboard after login', async () => {
    let loggedIn = false
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string, init: RequestInit = {}) => {
        if (url === '/api/auth/csrf') return json(200, { headerName: 'X-XSRF-TOKEN', token: 't' })
        if (url === '/api/auth/me') return loggedIn ? json(200, cashier) : json(401, { code: 'UNAUTHENTICATED' })
        if (url === '/api/auth/login' && init.method === 'POST') {
          loggedIn = true
          return json(200, cashier)
        }
        return json(404, { code: 'NOT_FOUND' })
      }),
    )
    window.history.pushState({}, '', '/app')
    const { default: App } = await import('./App') // the router reads the URL when it is created
    render(<App />)

    const loginField = await screen.findByLabelText('Téléphone ou e-mail', {}, { timeout: 5000 })
    expect(window.location.pathname).toBe('/login')

    fireEvent.change(loginField, { target: { value: '0550000002' } })
    fireEvent.change(screen.getByLabelText('Mot de passe'), { target: { value: 'secret-123' } })
    await act(async () => {
      fireEvent.click(screen.getByRole('button', { name: 'Se connecter' }))
    })

    expect(await screen.findByText('Bienvenue, Caissier Démo', {}, { timeout: 5000 })).toBeTruthy()
    expect(window.location.pathname).toBe('/app')
    // the menu follows the permissions: a cashier has no purchases and no settings
    expect(screen.getByText('Ventes')).toBeTruthy()
    expect(screen.getByText('Paiements & trésorerie')).toBeTruthy()
    expect(screen.queryByText('Achats')).toBeNull()
    expect(screen.queryByText('Paramètres')).toBeNull()
  }, 60_000) // the first render loads the whole of antd in the simulated browser: slow
})
