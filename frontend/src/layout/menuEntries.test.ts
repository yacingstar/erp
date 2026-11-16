import { describe, expect, it } from 'vitest'
import { entryOfPath, MENU_AREAS, visibleEntries, visibleMenuAreas } from './menu'

const area = (key: string) => MENU_AREAS.find((candidate) => candidate.key === key)!
const entries = (key: string, permissions: string[]) => visibleEntries(area(key), permissions).map((entry) => entry.key)

describe('menu sub-entries', () => {
  it('Données de base: all five screens with masterdata.view', () => {
    expect(entries('masterdata', ['masterdata.view'])).toEqual([
      'products',
      'families',
      'customers',
      'suppliers',
      'reference-data',
    ])
  })

  it('Données de base: no screen without masterdata.view, even with masterdata.edit alone', () => {
    expect(entries('masterdata', [])).toEqual([])
    expect(entries('masterdata', ['masterdata.edit', 'masterdata.prices.edit'])).toEqual([])
    expect(entries('masterdata', ['sales.view'])).toEqual([])
  })

  it('Paramètres: Société, Dépôts and Droit de timbre need platform.settings.edit; Utilisateurs and Rôles platform.users.manage', () => {
    expect(entries('settings', ['platform.settings.edit'])).toEqual(['company', 'depots', 'stamp-duty'])
    expect(entries('settings', ['platform.users.manage'])).toEqual(['users', 'roles'])
    expect(entries('settings', ['masterdata.view'])).toEqual([])
  })

  it('Achats: the four document lists with purchases.view', () => {
    expect(entries('purchases', ['purchases.view'])).toEqual(['orders', 'receipts', 'invoices', 'credit-notes'])
    expect(entries('purchases', ['purchases.create'])).toEqual([])
  })

  it('Stock: Valorisation needs masterdata.cost.view too', () => {
    expect(entries('stock', ['stock.view'])).toEqual(['levels', 'card', 'transfers', 'counts'])
    expect(entries('stock', ['stock.view', 'masterdata.cost.view'])).toEqual(['levels', 'card', 'valuation', 'transfers', 'counts'])
    expect(entries('stock', ['masterdata.cost.view'])).toEqual([])
  })

  it('Ventes: the four document lists with sales.view, Vente comptoir with sales.counter', () => {
    expect(entries('sales', ['sales.view'])).toEqual(['proformas', 'deliveries', 'sales-invoices', 'sales-credit-notes'])
    expect(entries('sales', ['sales.counter'])).toEqual(['counter'])
    expect(entries('sales', ['sales.view', 'sales.counter'])).toHaveLength(5)
    expect(entries('sales', ['sales.create'])).toEqual([])
  })

  it('Paiements: each screen by its permission; Caisses with treasury.view OR treasury.cash_session', () => {
    expect(entries('payments', ['payments.view'])).toEqual(['payment-receipts', 'payment-disbursements', 'instruments', 'statements'])
    expect(entries('payments', ['treasury.cash_session'])).toEqual(['cash'])
    expect(entries('payments', ['treasury.view'])).toEqual(['cash', 'treasury-accounts'])
    expect(entries('payments', ['reports.finance'])).toEqual(['receivables', 'payables'])
    expect(entries('payments', ['sales.view', 'platform.settings.edit'])).toEqual([])
    // a cashier (payments.view, receive, cash session) sees the area and its screens
    expect(visibleMenuAreas(['payments.view', 'treasury.cash_session']).map((a) => a.key)).toContain('payments')
    expect(visibleMenuAreas(['reports.finance']).map((a) => a.key)).toContain('payments')
  })

  it('Rapports: each report by its permission; Marges needs masterdata.cost.view too; Achats only purchases.view', () => {
    expect(entries('reports', ['reports.sales', 'reports.margins', 'reports.stock', 'reports.finance', 'reports.accounting_export',
      'purchases.view', 'masterdata.cost.view'])).toEqual([
      'sales-report', 'margins-report', 'purchases-report', 'stock-moves-report', 'cash-journal', 'accounting-export',
    ])
    expect(entries('reports', ['reports.margins'])).toEqual([])
    expect(entries('reports', ['reports.sales'])).toEqual(['sales-report'])
    // a storekeeper (purchases.view, no reports.*) sees Rapports > Achats
    expect(visibleMenuAreas(['purchases.view']).map((a) => a.key)).toContain('reports')
    expect(entries('reports', ['purchases.view'])).toEqual(['purchases-report'])
    expect(visibleMenuAreas(['sales.view']).map((a) => a.key)).not.toContain('reports')
  })

  it('a user with both permissions sees both folders; a manager of users sees Paramètres with Utilisateurs and Rôles', () => {
    const both = ['masterdata.view', 'platform.settings.edit']
    expect(visibleMenuAreas(both).map((a) => a.key)).toEqual(['dashboard', 'masterdata', 'settings'])
    expect(entries('masterdata', both)).toHaveLength(5)
    expect(entries('settings', both)).toHaveLength(3)

    const usersOnly = ['platform.users.manage']
    expect(visibleMenuAreas(usersOnly).map((a) => a.key)).toContain('settings')
    expect(entries('settings', usersOnly)).toEqual(['users', 'roles'])
  })

  it('every sub-entry lives under the URL of its area and has its own path', () => {
    const paths = MENU_AREAS.flatMap((a) => (a.children ?? []).map((entry) => ({ area: a.path, path: entry.path })))
    expect(paths.length).toBe(39) // 5 sales + 5 master data + 6 settings (Journal d'audit) + 4 purchases + 5 stock + 8 payments + 6 reports
    for (const { area: areaPath, path } of paths) expect(path.startsWith(areaPath + '/')).toBe(true)
    expect(new Set(paths.map((p) => p.path)).size).toBe(paths.length)
  })

  it('finds the selected sub-entry from the URL', () => {
    expect(entryOfPath('/app/masterdata/products')?.key).toBe('products')
    expect(entryOfPath('/app/masterdata/products/12')?.key).toBe('products')
    expect(entryOfPath('/app/settings/stamp-duty')?.key).toBe('stamp-duty')
    expect(entryOfPath('/app/masterdata')).toBeUndefined()
    expect(entryOfPath('/app/sales')).toBeUndefined()
  })
})
