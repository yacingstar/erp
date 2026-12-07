import { cleanup, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import ReferenceDataPage from '../masterdata/ReferenceDataPage'
import { fakeBackend, renderScreen } from '../test/render'
import { changeLanguage } from './index'
import { codeAndName, systemName, unitCode } from './systemLabels'

afterEach(async () => {
  cleanup()
  vi.unstubAllGlobals()
  await changeLanguage('fr')
})

const level = (id: number, name: string) => ({ id, name, sortOrder: id, isDefault: id === 1, active: true })

describe('built-in reference data', () => {
  it('an English user sees "Wholesale" for the seeded level; a renamed level shows its own name', async () => {
    fakeBackend((_method, url) => {
      if (url.startsWith('/api/masterdata/price-levels')) return [200, [level(1, 'Gros'), level(2, 'Revendeurs')]]
      if (url.startsWith('/api/masterdata/tax-rates')) return [200, []]
      return [404, { code: 'NOT_FOUND' }]
    })
    await renderScreen(<ReferenceDataPage />, { language: 'en' })
    screen.getByRole('tab', { name: 'Price levels' }).click()

    expect(await screen.findByText('Wholesale')).toBeTruthy()
    expect(screen.getByText('Revendeurs')).toBeTruthy()
    expect(screen.queryByText('Gros')).toBeNull()
  })

  it('translates only a row that still has its seeded name and code', async () => {
    await changeLanguage('en')
    expect(codeAndName('customer', { code: 'COMPTOIR', name: 'Client comptoir' })).toBe('COMPTOIR — Counter customer')
    expect(codeAndName('depot', { code: 'PRIN', name: 'Hangar Rouiba' })).toBe('PRIN — Hangar Rouiba')
    expect(codeAndName('account', { code: 'CAISSE2', name: 'Caisse principale' })).toBe('CAISSE2 — Caisse principale')
    expect(systemName('role', 'Propriétaire')).toBe('Owner')
    expect(unitCode('PCS')).toBe('pcs')
    expect(unitCode('CRT')).toBe('CRT')
  })

  it('French keeps the stored text', async () => {
    await changeLanguage('fr')
    for (const [kind, name] of [['priceLevel', 'Demi-gros'], ['role', 'Gérant'], ['unit', 'Mètre'], ['taxRate', 'Exonéré']] as const) {
      expect(systemName(kind, name)).toBe(name)
    }
    expect(unitCode('PCS')).toBe('PCS')
  })
})
