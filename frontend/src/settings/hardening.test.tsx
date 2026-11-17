/**
 * Prompt 24 (hardening sweep), the screens: optimistic locking (« recharger ? »), the read-only settings of a Gérant
 * (platform.settings.view), the « Journal d'audit », the cash journal's cash boxes with reports.finance alone, the menu,
 * and the small pure helpers behind them.
 */
import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { Form, Input } from 'antd'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client'
import { isStaleVersion, withVersion } from '../api/staleVersion'
import { EntityDrawer } from '../crud/EntityDrawer'
import { changeLanguage } from '../i18n'
import { MENU_AREAS, visibleEntries } from '../layout/menu'
import type { CompanySettings } from '../masterdata/types'
import { toAllocationRequests, valuesOfAllocations } from '../payments/allocation'
import CashJournalPage from '../reports/CashJournalPage'
import { fakeBackend, renderRoutes, renderScreen } from '../test/render'
import { auditChanges, auditQuery, auditValueText, type AuditEntry } from './auditApi'
import AuditPage from './AuditPage'
import CompanyPage from './CompanyPage'

afterEach(async () => {
  cleanup()
  vi.unstubAllGlobals()
  await changeLanguage('fr')
})

const STALE_TITLE = "Ce document a été modifié par quelqu'un d'autre : recharger ?"
const stale = () => [409, { code: 'STALE_VERSION', message: 'x', details: { currentVersion: 8 } }] as [number, unknown]

const company: CompanySettings = {
  id: 9, legalName: 'Démo Grossiste SARL', tradeName: null, legalForm: 'SARL', address: null, wilaya: null,
  commune: null, phone: null, email: null, rc: null, nif: null, nis: null, ai: null, rib: null, bankName: null,
  taxRegime: 'NORMAL', allowNegativeStock: false, maxDiscountPct: 5, documentLanguage: 'FR', capitalSocial: null,
  hasLogo: false, currency: 'DZD', updatedAt: '2026-11-01T10:00:00Z', version: 7,
}

describe('optimistic locking (V22)', () => {
  it('Société: the PUT carries the loaded version; 409 STALE_VERSION asks « recharger ? » and shows the server version', async () => {
    let current = company
    const calls = fakeBackend((method) => {
      if (method === 'PUT') {
        current = { ...company, legalName: 'Changé par un autre', version: 8 }
        return stale()
      }
      return [200, current]
    })
    await renderScreen(<CompanyPage />)
    fireEvent.change(await screen.findByLabelText('Raison sociale'), { target: { value: 'Ma version' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getAllByText(STALE_TITLE).length).toBeGreaterThan(0)
    expect(calls.find((c) => c.method === 'PUT')?.body).toMatchObject({ legalName: 'Ma version', version: 7 })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Recharger' }))
    await waitFor(() => expect(screen.getByLabelText<HTMLInputElement>('Raison sociale').value).toBe('Changé par un autre'))
  })

  it('a side form (products, customers, suppliers): STALE_VERSION asks « recharger ? », then the form starts again', async () => {
    const save = vi.fn(async () => {
      throw new ApiError(409, 'STALE_VERSION', 'x', {})
    })
    const onReload = vi.fn(async () => undefined)
    await renderScreen(
      <EntityDrawer<{ name: string }, unknown>
        open
        onClose={() => {}}
        formKey="edit-1"
        title="Article"
        initialValues={{ name: 'Lait' }}
        save={save}
        onSaved={() => {}}
        onReload={onReload}
      >
        {() => (
          <Form.Item name="name" label="Nom">
            <Input />
          </Form.Item>
        )}
      </EntityDrawer>,
    )
    fireEvent.change(await screen.findByLabelText('Nom'), { target: { value: 'Lait entier' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))
    // the drawer is a dialog too: take the one that asks the question (antd gives every aria id the same value in jsdom)
    const dialog = await waitFor(() => {
      const found = screen.getAllByRole('dialog').find((d) => d.textContent?.includes(STALE_TITLE))
      expect(found).toBeTruthy()
      return found!
    })
    expect(screen.queryByText('Ce document a été modifié par quelqu\'un d\'autre : rechargez-le.')).toBeNull()
    fireEvent.click(within(dialog).getByRole('button', { name: 'Recharger' }))
    await waitFor(() => expect(onReload).toHaveBeenCalledTimes(1))
    // a new form instance from the (reloaded) initial values
    await waitFor(() => expect(screen.getByLabelText<HTMLInputElement>('Nom').value).toBe('Lait'))
  })

  it('helpers: STALE_VERSION is recognised, the version is added to a body', () => {
    expect(isStaleVersion(new ApiError(409, 'STALE_VERSION', 'x'))).toBe(true)
    expect(isStaleVersion(new ApiError(409, 'NOT_DRAFT', 'x'))).toBe(false)
    expect(withVersion({ a: 1 }, 4)).toEqual({ a: 1, version: 4 })
    expect(withVersion({ a: 1 }, undefined)).toEqual({ a: 1 })
  })
})

describe('platform.settings.view: the Gérant reads the settings', () => {
  it('Société is read-only: no Enregistrer, no logo buttons, the fields are disabled, a notice says why', async () => {
    const calls = fakeBackend(() => [200, company])
    await renderScreen(<CompanyPage />, { permissions: ['platform.settings.view'] })
    const name = await screen.findByLabelText<HTMLInputElement>('Raison sociale')
    expect(name.disabled).toBe(true)
    expect(screen.getByText(/Lecture seule/)).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Enregistrer' })).toBeNull()
    expect(screen.queryByRole('button', { name: /logo/i })).toBeNull()
    expect(calls.every((c) => c.method === 'GET')).toBe(true)
  })

  it('menu: Société, Dépôts, Droit de timbre with .view or .edit; Journal d’audit with platform.audit.view', () => {
    const settings = MENU_AREAS.find((a) => a.key === 'settings')!
    const keys = (permissions: string[]) => visibleEntries(settings, permissions).map((e) => e.key)
    expect(keys(['platform.settings.view'])).toEqual(['company', 'depots', 'stamp-duty'])
    expect(keys(['platform.settings.edit'])).toEqual(['company', 'depots', 'stamp-duty'])
    expect(keys(['platform.audit.view'])).toEqual(['audit'])
    expect(keys(['masterdata.view'])).toEqual([])
  })
})

const ENTRIES: AuditEntry[] = [
  {
    id: 12, at: '2026-11-16T09:30:00Z', userId: 1, userName: 'Propriétaire Démo', companyId: 9, companyName: 'Démo Grossiste SARL',
    entityType: 'product', entityId: 5,
    action: 'PRICE_CHANGE', oldValues: { code: 'LAIT', prices: { 'Gros / PCS': 100 } },
    newValues: { code: 'LAIT', prices: { 'Gros / PCS': 120 } },
  },
  {
    id: 11, at: '2026-11-16T09:00:00Z', userId: null, userName: null, companyId: null, companyName: null, entityType: 'tenant',
    entityId: 10,
    action: 'TENANT_UPDATE', oldValues: { status: 'ACTIVE' }, newValues: { status: 'SUSPENDED' },
  },
]

describe("Journal d'audit", () => {
  it('lists the rows, filters by action, and the detail shows every field before → after', async () => {
    const calls = fakeBackend((_method, url) => {
      if (url === '/api/settings/audit/options') {
        return [200, { entityTypes: ['product', 'tenant'], actions: ['PRICE_CHANGE', 'TENANT_UPDATE'], users: [{ id: 1, name: 'Propriétaire Démo' }] }]
      }
      if (url.startsWith('/api/settings/audit?')) {
        const items = url.includes('action=PRICE_CHANGE') ? ENTRIES.slice(0, 1) : ENTRIES
        return [200, { items, page: 0, size: 50, totalItems: items.length, totalPages: 1 }]
      }
      return [404, { code: 'NOT_FOUND', message: 'x' }]
    })
    await renderRoutes({ '/app/settings/audit': <AuditPage /> }, '/app/settings/audit', { permissions: ['platform.audit.view'] })
    expect(await screen.findByText('Modification des prix')).toBeTruthy()
    expect(screen.getByText('Plateforme (administrateur)')).toBeTruthy() // the CLI row has no user
    expect(screen.getByText('Article #5')).toBeTruthy()
    // the company of each row (V23); a tenant-level row (users, roles, subscription) says so
    expect(screen.getByText('Démo Grossiste SARL')).toBeTruthy()
    expect(screen.getByText('Toutes (utilisateurs, rôles, abonnement)')).toBeTruthy()

    fireEvent.mouseDown(screen.getByLabelText('Action'))
    const option = await waitFor(() => {
      const found = [...document.querySelectorAll<HTMLElement>('.ant-select-item-option')].find((o) => o.textContent === 'Modification des prix')
      expect(found).toBeTruthy()
      return found!
    })
    fireEvent.click(option)
    await waitFor(() => expect(calls.some((c) => c.url === '/api/settings/audit?action=PRICE_CHANGE&page=0&size=50')).toBe(true))
    await waitFor(() => expect(screen.queryByText('Abonnement #10')).toBeNull())

    fireEvent.click(screen.getByText('Article #5'))
    const drawer = await screen.findByRole('dialog')
    expect(within(drawer).getByText('prices › Gros / PCS')).toBeTruthy()
    expect(within(drawer).getByText('100')).toBeTruthy()
    expect(within(drawer).getByText('120')).toBeTruthy()
    expect(within(drawer).getByText('Avant')).toBeTruthy()
  })

  it('helpers: the query keeps a fixed order and leaves empty filters out; nested values are flattened', () => {
    expect(auditQuery({ action: 'PRICE_CHANGE', userId: 3, from: '2026-11-01', to: '2026-11-30', entityType: '' }, 2, 20))
      .toBe('userId=3&action=PRICE_CHANGE&from=2026-11-01&to=2026-11-30&page=2&size=20')
    expect(auditChanges(ENTRIES[0])).toEqual([
      { field: 'code', before: 'LAIT', after: 'LAIT' },
      { field: 'prices › Gros / PCS', before: 100, after: 120 },
    ])
    expect(auditChanges({ oldValues: null, newValues: { number: 'FA-1' } })).toEqual([{ field: 'number', before: undefined, after: 'FA-1' }])
    expect(auditValueText(null)).toBe('')
    expect(auditValueText(false)).toBe('false')
    expect(auditValueText([1, 2])).toBe('[1,2]')
  })
})

describe('cash journal (report 23 remark 4)', () => {
  it('the cash boxes come from /reports/cash-journal/accounts: reports.finance is enough, no treasury.view', async () => {
    const calls = fakeBackend((_method, url) => {
      if (url === '/api/reports/cash-journal/accounts') return [200, [{ id: 9, code: 'CAISSE', name: 'Caisse principale', active: true }]]
      if (url.startsWith('/api/reports/cash-journal?')) {
        return [200, {
          accountId: 9, accountCode: 'CAISSE', accountName: 'Caisse principale', currency: 'DZD', from: '2026-11-01',
          to: '2026-11-30', openingBalance: 0,
          page: { items: [], page: 0, size: 50, totalItems: 0, totalPages: 0, totals: null },
        }]
      }
      return [403, { code: 'FORBIDDEN', message: 'x' }]
    })
    await renderRoutes({ '/app/reports/cash-journal': <CashJournalPage /> }, '/app/reports/cash-journal', { permissions: ['reports.finance'] })
    await waitFor(() => expect(calls.some((c) => c.url.startsWith('/api/reports/cash-journal?') && c.url.includes('accountId=9'))).toBe(true))
    expect(calls.some((c) => c.url.startsWith('/api/treasury/'))).toBe(false)
  })
})

describe('refund allocations (helpers)', () => {
  it('credit notes and advances become creditNoteId / refundedPaymentId, and back', () => {
    const items = [
      { type: 'CREDIT_NOTE' as const, id: 21, total: 500, credited: 0, paid: 0, remaining: 500 },
      { type: 'ADVANCE' as const, id: 30, total: 800, credited: 0, paid: 0, remaining: 800 },
    ]
    expect(toAllocationRequests(items, { 'CREDIT_NOTE-21': 300, 'ADVANCE-30': 800 })).toEqual([
      { creditNoteId: 21, amount: 300 },
      { refundedPaymentId: 30, amount: 800 },
    ])
    expect(valuesOfAllocations([{ creditNoteId: 21, amount: 300 }, { refundedPaymentId: 30, amount: 800 }])).toEqual({
      'CREDIT_NOTE-21': 300,
      'ADVANCE-30': 800,
    })
  })
})
