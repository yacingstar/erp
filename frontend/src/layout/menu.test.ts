import { describe, expect, it } from 'vitest'
import { areaOfPath, visibleMenuAreas } from './menu'

const keys = (permissions: string[]) => visibleMenuAreas(permissions).map((area) => area.key)

describe('side menu', () => {
  it('shows only the dashboard without any permission', () => {
    expect(keys([])).toEqual(['dashboard'])
  })

  it('shows the areas of a cashier (Caissier role), in menu order', () => {
    const cashier = [
      'masterdata.view',
      'sales.view',
      'sales.counter',
      'stock.view',
      'payments.view',
      'payments.receive',
      'treasury.cash_session',
    ]
    expect(keys(cashier)).toEqual(['dashboard', 'sales', 'stock', 'payments', 'masterdata'])
  })

  it('shows "Paiements & trésorerie" for a treasury permission alone', () => {
    expect(keys(['treasury.view'])).toEqual(['dashboard', 'payments'])
  })

  it('matches whole prefixes: reports.sales does not open the sales area (only Rapports)', () => {
    expect(keys(['reports.sales'])).toEqual(['dashboard', 'reports'])
  })

  it('shows everything to the owner', () => {
    const owner = ['sales.view', 'purchases.view', 'stock.view', 'payments.view', 'masterdata.view', 'platform.users.manage']
    expect(keys(owner)).toEqual(['dashboard', 'sales', 'purchases', 'stock', 'payments', 'reports', 'masterdata', 'settings'])
  })

  it('finds the selected entry from the URL', () => {
    expect(areaOfPath('/app')?.key).toBe('dashboard')
    expect(areaOfPath('/app/sales')?.key).toBe('sales')
    expect(areaOfPath('/app/sales/invoices/12')?.key).toBe('sales')
    expect(areaOfPath('/app/change-password')).toBeUndefined()
  })
})
