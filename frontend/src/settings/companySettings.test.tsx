import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { CompanySettings } from '../masterdata/types'
import { fakeBackend, renderScreen } from '../test/render'
import CompanyPage from './CompanyPage'

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

const company: CompanySettings = {
  id: 9,
  legalName: 'Démo Grossiste SARL',
  tradeName: null,
  legalForm: 'SARL',
  address: null,
  wilaya: null,
  commune: null,
  phone: null,
  email: null,
  rc: null,
  nif: null,
  nis: null,
  ai: null,
  rib: null,
  bankName: null,
  taxRegime: 'NORMAL',
  allowNegativeStock: true,
  currency: 'DZD',
  updatedAt: '2026-11-01T10:00:00Z',
}

/** Report 15 remark 10: PUT = the whole object, so a settings save that leaves the field out would reset it. */
describe('Paramètres > Société: Autoriser le stock négatif', () => {
  it('saving the company info keeps allowNegativeStock (always sent)', async () => {
    const calls = fakeBackend((method, _url, body) => (method === 'PUT' ? [200, { ...company, ...(body as object) }] : [200, company]))
    await renderScreen(<CompanyPage />)
    const toggle = await screen.findByRole('switch', { name: 'Autoriser le stock négatif' })
    expect(toggle.getAttribute('aria-checked')).toBe('true')

    fireEvent.change(screen.getByLabelText('Raison sociale'), { target: { value: 'Démo Grossiste SPA' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT')).toBe(true))
    expect(calls.find((c) => c.method === 'PUT')?.body).toMatchObject({ legalName: 'Démo Grossiste SPA', allowNegativeStock: true })
  })

  it('switching it off sends false (not a missing field)', async () => {
    const calls = fakeBackend((method, _url, body) => (method === 'PUT' ? [200, { ...company, ...(body as object) }] : [200, company]))
    await renderScreen(<CompanyPage />)
    fireEvent.click(await screen.findByRole('switch', { name: 'Autoriser le stock négatif' }))
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT')).toBe(true))
    expect(calls.find((c) => c.method === 'PUT')?.body).toMatchObject({ allowNegativeStock: false })
  })
})
