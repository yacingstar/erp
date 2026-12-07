import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createMemoryRouter, RouterProvider } from 'react-router'
import type { Me } from '../api/auth'
import { RequireSession } from '../auth/RequireSession'
import { ME_KEY } from '../auth/session'
import { changeLanguage } from '../i18n'
import { LocaleProvider } from '../i18n/LocaleProvider'
import ChoosePasswordPage from '../pages/ChoosePasswordPage'
import { fakeBackend, makeMe, renderScreen } from '../test/render'
import DepotsPage from './DepotsPage'
import RolesPage from './RolesPage'
import UsersPage from './UsersPage'
import type { PermissionGroup, PlanUsage, Role, UserDetail } from './usersApi'

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

const MANAGER = ['platform.users.manage', 'platform.settings.edit', 'masterdata.view', 'sales.counter', 'stock.view']

const plan = (users: [number, number | null], depots: [number, number | null] = [1, null]): PlanUsage => ({
  plan: 'STANDARD',
  users: { current: users[0], max: users[1] },
  depots: { current: depots[0], max: depots[1] },
})

const NEW_USER: UserDetail = {
  id: 5,
  fullName: 'Caissier PRIN',
  phone: '+213550112233',
  email: null,
  language: 'fr',
  owner: false,
  active: true,
  locked: false,
  lockedUntil: null,
  mustChangePassword: true,
  lastLoginAt: null,
  createdAt: '2026-11-15T10:00:00Z',
  updatedAt: '2026-11-15T10:00:00Z',
  manageable: true,
  self: false,
  accesses: [],
}

const OPTIONS = {
  companies: [{ id: 9, name: 'Démo Grossiste SARL', depots: [{ id: 7, code: 'PRIN', name: 'Dépôt principal' }] }],
  roles: [{ id: 3, name: 'Caissier', system: true, permissions: ['sales.counter'] }],
}

function usersBackend(usage: PlanUsage, extra: (method: string, url: string) => [number, unknown] | undefined = () => undefined) {
  return fakeBackend((method, url) => {
    const answer = extra(method, url)
    if (answer !== undefined) return answer
    if (url === '/api/settings/plan') return [200, usage]
    if (url === '/api/settings/users/options') return [200, OPTIONS]
    if (method === 'POST' && url === '/api/settings/users') {
      return [201, { user: NEW_USER, temporaryPassword: 'Ab3dEfGh2jKm' }]
    }
    if (url === '/api/settings/users/5') return [200, NEW_USER]
    if (url.startsWith('/api/settings/users?')) return [200, []]
    return [404, { code: 'NOT_FOUND', message: 'x' }]
  })
}

describe('Paramètres > Utilisateurs', () => {
  it('creating a user shows the temporary password once, with a copy button and a clear warning', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    vi.stubGlobal('navigator', { ...navigator, clipboard: { writeText } })
    const calls = usersBackend(plan([4, 5]))
    await renderScreen(<UsersPage />, { permissions: MANAGER })

    expect(await screen.findByText('Utilisateurs : 4 / 5')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Nouvel utilisateur' }))
    fireEvent.change(await screen.findByLabelText('Nom complet'), { target: { value: 'Caissier PRIN' } })
    fireEvent.change(screen.getByLabelText('Téléphone'), { target: { value: '0550 11 22 33' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))

    await waitFor(() => expect(calls.some((c) => c.method === 'POST' && c.url === '/api/settings/users')).toBe(true))
    expect(calls.find((c) => c.method === 'POST')?.body).toEqual({
      fullName: 'Caissier PRIN',
      phone: '0550 11 22 33',
      email: null,
      language: 'fr',
      owner: false,
    })
    // (antd gives every aria id the same value in tests, so the dialog is found from its content)
    const dialog = (await screen.findByTestId('temporary-password')).closest<HTMLElement>('[role=dialog]')!
    expect(within(dialog).getByText('Utilisateur créé')).toBeTruthy()
    expect(within(dialog).getByTestId('temporary-password').textContent).toBe('Ab3dEfGh2jKm')
    expect(within(dialog).getByText(/il ne sera plus jamais affiché/)).toBeTruthy()
    expect(within(dialog).getByText('+213550112233')).toBeTruthy()

    fireEvent.click(within(dialog).getByRole('button', { name: 'Copier' }))
    await waitFor(() => expect(writeText).toHaveBeenCalledWith('Ab3dEfGh2jKm'))

    fireEvent.click(within(dialog).getByRole('button', { name: "J'ai noté le mot de passe" }))
    // the dialog closes (jsdom never ends antd's leave animation, so its last content stays until then)
    await waitFor(() => expect(dialog.className).toContain('ant-zoom-leave'))
  })

  it('a full plan is explained above the list', async () => {
    usersBackend(plan([5, 5]))
    await renderScreen(<UsersPage />, { permissions: MANAGER })
    expect(await screen.findByText('Utilisateurs : 5 / 5')).toBeTruthy()
    expect(screen.getByText(/Votre abonnement permet 5 utilisateurs actifs/)).toBeTruthy()
  })

  it('PLAN_LIMIT_REACHED from the server is explained in the form', async () => {
    usersBackend(plan([5, 5]), (method, url) =>
      method === 'POST' && url === '/api/settings/users'
        ? [409, { code: 'PLAN_LIMIT_REACHED', message: 'x', details: { resource: 'USERS', current: 5, max: 5 } }]
        : undefined,
    )
    await renderScreen(<UsersPage />, { permissions: MANAGER })
    fireEvent.click(await screen.findByRole('button', { name: 'Nouvel utilisateur' }))
    fireEvent.change(await screen.findByLabelText('Nom complet'), { target: { value: 'Sixième' } })
    fireEvent.change(screen.getByLabelText('E-mail'), { target: { value: 'six@example.dz' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))
    expect(await screen.findByText(/Limite de votre abonnement atteinte \(5 \/ 5\)/)).toBeTruthy()
  })

  it('a phone or an e-mail is required before sending', async () => {
    const calls = usersBackend(plan([1, null]))
    await renderScreen(<UsersPage />, { permissions: MANAGER })
    expect(await screen.findByText('Utilisateurs : 1 (illimité)')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Nouvel utilisateur' }))
    fireEvent.change(await screen.findByLabelText('Nom complet'), { target: { value: 'Sans login' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))
    expect(await screen.findByText('Saisissez un téléphone ou un e-mail.')).toBeTruthy()
    expect(calls.some((c) => c.method === 'POST')).toBe(false)
  })
})

describe('Paramètres > Dépôts: plan usage', () => {
  it('shows « Dépôts : 2 / 3 »', async () => {
    fakeBackend((_method, url) => {
      if (url === '/api/settings/plan') return [200, plan([1, null], [2, 3])]
      if (url.startsWith('/api/settings/depots')) return [200, []]
      return [404, { code: 'NOT_FOUND', message: 'x' }]
    })
    await renderScreen(<DepotsPage />, { permissions: MANAGER })
    expect(await screen.findByText('Dépôts : 2 / 3')).toBeTruthy()
  })
})

describe('Paramètres > Rôles: role editor', () => {
  const CATALOGUE: PermissionGroup[] = [
    {
      group: 'SALES',
      permissions: [
        { code: 'sales.counter', descriptionFr: 'Vente comptoir (créer, valider et encaisser)', descriptionAr: 'البيع في الشباك' },
      ],
    },
    {
      group: 'STOCK',
      permissions: [
        { code: 'stock.view', descriptionFr: 'Voir le stock par dépôt', descriptionAr: 'عرض المخزون' },
        { code: 'stock.adjust', descriptionFr: 'Saisir le stock initial et les ajustements', descriptionAr: 'إدخال المخزون' },
      ],
    },
  ]
  const CAISSIER: Role = {
    id: 3,
    name: 'Caissier',
    system: true,
    systemCode: 'CASHIER',
    active: true,
    permissions: ['sales.counter'],
    userCount: 2,
    updatedAt: '2026-11-01T10:00:00Z',
  }

  function rolesBackend() {
    return fakeBackend((method, url, body) => {
      if (url === '/api/settings/roles/permissions') return [200, CATALOGUE]
      if (url === '/api/settings/roles/3') return [200, CAISSIER]
      if (method === 'POST' && url === '/api/settings/roles') {
        return [201, { ...CAISSIER, ...(body as object), id: 8, system: false, systemCode: null, userCount: 0 }]
      }
      if (url === '/api/settings/roles/8') return [200, { ...CAISSIER, id: 8, system: false, name: 'Caissier (copie)' }]
      if (url.startsWith('/api/settings/roles?')) return [200, [CAISSIER]]
      return [404, { code: 'NOT_FOUND', message: 'x' }]
    })
  }

  const box = (label: RegExp) => screen.getByRole('checkbox', { name: label }) as HTMLInputElement

  it('a system role is read-only; « Dupliquer » makes an editable copy, grouped checkboxes, only grantable ones', async () => {
    const calls = rolesBackend()
    await renderScreen(<RolesPage />, { permissions: MANAGER })
    fireEvent.click(await screen.findByText('Caissier'))

    expect(await screen.findByText('Rôle prédéfini : lecture seule. Dupliquez-le pour créer un rôle personnalisé.')).toBeTruthy()
    await waitFor(() => expect(box(/^Vente comptoir/).checked).toBe(true))
    expect(box(/^Vente comptoir/).disabled).toBe(true)
    expect(screen.getByRole('group', { name: 'Ventes' })).toBeTruthy()
    expect(screen.getByRole('group', { name: 'Stock' })).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Enregistrer' })).toBeNull()

    const duplicates = screen.getAllByRole('button', { name: 'Dupliquer' })
    fireEvent.click(duplicates[duplicates.length - 1])
    await waitFor(() => expect(screen.getByLabelText<HTMLInputElement>('Nom').value).toBe('Caissier (copie)'))
    expect(box(/^Vente comptoir/).checked).toBe(true)
    expect(box(/^Vente comptoir/).disabled).toBe(false)
    // the manager has stock.view but not stock.adjust: that one can't be given
    expect(box(/^Saisir le stock initial/).disabled).toBe(true)
    fireEvent.click(box(/^Voir le stock par dépôt/))
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))

    await waitFor(() => expect(calls.some((c) => c.method === 'POST' && c.url === '/api/settings/roles')).toBe(true))
    expect(calls.find((c) => c.method === 'POST')?.body).toEqual({
      name: 'Caissier (copie)',
      permissions: ['sales.counter', 'stock.view'],
    })
  })

  it('shows the Arabic descriptions in Arabic', async () => {
    rolesBackend()
    await renderScreen(<RolesPage />, { permissions: MANAGER, language: 'ar' })
    fireEvent.click(await screen.findByText('أمين الصندوق'))
    expect(await screen.findByRole('checkbox', { name: /البيع في الشباك/ })).toBeTruthy()
    expect(screen.getByRole('group', { name: 'المبيعات' })).toBeTruthy()
    await changeLanguage('fr')
  })
})

describe('first login with a temporary password', () => {
  it('only « Choisissez votre mot de passe » is reachable; after the change the asked page opens', async () => {
    await changeLanguage('fr')
    const me: Me = { ...makeMe(['sales.view']), user: { ...makeMe([]).user, mustChangePassword: true } }
    const calls = fakeBackend((method, url) => {
      if (method === 'POST' && url === '/api/auth/change-password') return [204, null]
      if (url === '/api/auth/me') return [200, { ...me, user: { ...me.user, mustChangePassword: false } }]
      return [404, { code: 'NOT_FOUND', message: 'x' }]
    })
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    queryClient.setQueryData(ME_KEY, me)
    const router = createMemoryRouter(
      [
        {
          element: <RequireSession />,
          children: [
            { path: '/choose-password', element: <ChoosePasswordPage /> },
            { path: '/app/sales/invoices', element: <div>Liste des factures</div> },
            { path: '/app', element: <div>Accueil</div> },
          ],
        },
      ],
      { initialEntries: ['/app/sales/invoices'] },
    )
    render(
      <QueryClientProvider client={queryClient}>
        <LocaleProvider>
          <RouterProvider router={router} />
        </LocaleProvider>
      </QueryClientProvider>,
    )

    expect(await screen.findByText('Choisissez votre mot de passe')).toBeTruthy()
    expect(router.state.location.pathname).toBe('/choose-password')
    expect(screen.queryByText('Liste des factures')).toBeNull()
    // any other URL comes back here
    await router.navigate('/app')
    await waitFor(() => expect(router.state.location.pathname).toBe('/choose-password'))
    expect(screen.queryByText('Accueil')).toBeNull()

    fireEvent.change(await screen.findByLabelText('Mot de passe temporaire'), { target: { value: 'Ab3dEfGh2jKm' } })
    fireEvent.change(screen.getByLabelText('Nouveau mot de passe'), { target: { value: 'Mon-Mot-2026' } })
    fireEvent.change(screen.getByLabelText('Confirmer le nouveau mot de passe'), { target: { value: 'Mon-Mot-2026' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer et continuer' }))

    await waitFor(() => expect(calls.some((c) => c.url === '/api/auth/change-password')).toBe(true))
    expect(calls.find((c) => c.url === '/api/auth/change-password')?.body).toEqual({
      currentPassword: 'Ab3dEfGh2jKm',
      newPassword: 'Mon-Mot-2026',
    })
    await waitFor(() => expect(router.state.location.pathname).toBe('/app'))
    expect(await screen.findByText('Accueil')).toBeTruthy()
  })
})
