import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { CompanySettings } from '../masterdata/types'
import { EDITOR, fakeBackend, makeMe, renderScreen, type FakeCall } from '../test/render'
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
  maxDiscountPct: 5,
  documentLanguage: 'BILINGUAL',
  capitalSocial: 1000000,
  hasLogo: false,
  currency: 'DZD',
  updatedAt: '2026-11-01T10:00:00Z',
  version: 1,
}

/**
 * The company endpoints. A save also refreshes the session (`me`, CompanyPage invalidates ME_KEY): /api/auth/me must
 * answer a user, not the company (else `me.permissions` is undefined and React reports unhandled errors).
 */
function companyBackend(method: string, url: string, body: unknown): [number, unknown] {
  if (url === '/api/auth/me') return [200, makeMe(EDITOR)]
  return method === 'PUT' ? [200, { ...company, ...(body as object) }] : [200, company]
}

/** Report 15 remark 10: PUT = the whole object, so a settings save that leaves the field out would reset it. */
describe('Paramètres > Société: Autoriser le stock négatif', () => {
  it('saving the company info keeps allowNegativeStock (always sent)', async () => {
    const calls = fakeBackend(companyBackend)
    await renderScreen(<CompanyPage />)
    const toggle = await screen.findByRole('switch', { name: 'Autoriser le stock négatif' })
    expect(toggle.getAttribute('aria-checked')).toBe('true')

    fireEvent.change(screen.getByLabelText('Raison sociale'), { target: { value: 'Démo Grossiste SPA' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT')).toBe(true))
    expect(calls.find((c) => c.method === 'PUT')?.body).toMatchObject({ legalName: 'Démo Grossiste SPA', allowNegativeStock: true })
  })

  it('switching it off sends false (not a missing field)', async () => {
    const calls = fakeBackend(companyBackend)
    await renderScreen(<CompanyPage />)
    fireEvent.click(await screen.findByRole('switch', { name: 'Autoriser le stock négatif' }))
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT')).toBe(true))
    expect(calls.find((c) => c.method === 'PUT')?.body).toMatchObject({ allowNegativeStock: false })
  })
})

describe('Paramètres > Société: every field of reports 15 / 17 / 18 / 19 is always sent', () => {
  it('saving the company info keeps allowNegativeStock, maxDiscountPct, documentLanguage and capitalSocial', async () => {
    const calls = fakeBackend(companyBackend)
    await renderScreen(<CompanyPage />)
    fireEvent.change(await screen.findByLabelText('Raison sociale'), { target: { value: 'Démo Grossiste SPA' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT')).toBe(true))
    const body = calls.find((c) => c.method === 'PUT')?.body as Record<string, unknown>
    expect(body).toMatchObject({
      legalName: 'Démo Grossiste SPA',
      allowNegativeStock: true,
      maxDiscountPct: 5,
      documentLanguage: 'BILINGUAL',
      capitalSocial: 1000000,
      taxRegime: 'NORMAL',
    })
    // read-only fields are never sent
    expect(Object.keys(body)).not.toContain('hasLogo')
    expect(Object.keys(body)).not.toContain('currency')
  })

  it('changed values are sent; an emptied capital is sent as null, an emptied max discount as 0', async () => {
    const calls = fakeBackend(companyBackend)
    await renderScreen(<CompanyPage />)
    fireEvent.change(await screen.findByLabelText('Capital social'), { target: { value: '' } })
    fireEvent.change(screen.getByLabelText('Remise maximale sans autorisation'), { target: { value: '' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT')).toBe(true))
    expect(calls.find((c) => c.method === 'PUT')?.body).toMatchObject({ capitalSocial: null, maxDiscountPct: 0, documentLanguage: 'BILINGUAL' })
  })

  it('a max discount above 100 is refused before sending', async () => {
    const calls = fakeBackend(() => [200, company])
    await renderScreen(<CompanyPage />)
    fireEvent.change(await screen.findByLabelText('Remise maximale sans autorisation'), { target: { value: '120' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))
    expect(await screen.findByText('La valeur doit être au plus 100.')).toBeTruthy()
    expect(calls.some((c) => c.method === 'PUT')).toBe(false)
  })

  it('logo: too large or not PNG / JPEG refused at once; a PNG is uploaded (multipart) and previewed; delete', async () => {
    const calls = fakeBackend((method, url) => {
      if (url === '/api/settings/company/logo' && method === 'POST') return [200, { contentType: 'image/png', size: 10 }]
      if (url === '/api/settings/company/logo' && method === 'DELETE') return [204, null]
      return [200, company]
    })
    await renderScreen(<CompanyPage />)
    expect(await screen.findByText('Aucun logo.')).toBeTruthy()
    const input = screen.getByLabelText('Fichier du logo')
    const big = new File([new Uint8Array(512_001)], 'logo.png', { type: 'image/png' })
    await act(async () => {
      fireEvent.change(input, { target: { files: [big] } })
    })
    expect(await screen.findByText('Logo trop volumineux : 500 Ko au maximum.')).toBeTruthy()
    const gif = new File([new Uint8Array(10)], 'logo.gif', { type: 'image/gif' })
    await act(async () => {
      fireEvent.change(input, { target: { files: [gif] } })
    })
    expect(await screen.findByText('Format non pris en charge : PNG ou JPEG uniquement.')).toBeTruthy()
    expect(calls.some((c) => c.url === '/api/settings/company/logo')).toBe(false)

    const png = new File([new Uint8Array(512_000)], 'logo.png', { type: 'image/png' })
    await act(async () => {
      fireEvent.change(input, { target: { files: [png] } })
    })
    await waitFor(() => expect(screen.getByTestId('logo-preview')).toBeTruthy())
    const upload = calls.find((c) => c.method === 'POST' && c.url === '/api/settings/company/logo') as FakeCall
    expect(upload.body).toBeInstanceOf(FormData)
    expect(((upload.body as FormData).get('file') as File).name).toBe('logo.png')

    fireEvent.click(screen.getByRole('button', { name: 'Supprimer le logo' }))
    fireEvent.click(await screen.findByRole('button', { name: 'Supprimer' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'DELETE')).toBe(true))
    expect(await screen.findByText('Aucun logo.')).toBeTruthy()
  })
})
