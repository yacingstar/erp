import { describe, expect, it } from 'vitest'
import { autoAllocate, oldestDueFirst, summarize, toAllocationRequests, valuesOfAllocations } from './allocation'
import { closingDifference, isCancellable, openingGap } from './cashLogic'
import type { OpenItem } from './types'

const item = (type: OpenItem['type'], id: number, dueDate: string, remaining: number, docDate = dueDate): OpenItem => ({
  type,
  id,
  number: type === 'INVOICE' ? `FA-${id}` : undefined,
  docDate,
  dueDate,
  total: remaining,
  credited: 0,
  paid: 0,
  remaining,
})

// the report 20 example: opening balance 500 (day -100), I4 2 000 due -30, I3 1 000 due -5
const OPENING = item('OPENING_BALANCE', 1, '2026-08-07', 500)
const I3 = item('INVOICE', 3, '2026-11-10', 1000, '2026-10-01')
const I4 = item('INVOICE', 4, '2026-10-16', 2000, '2026-09-16')
const ITEMS = [I3, OPENING, I4]

describe('allocation table logic', () => {
  it('sorts oldest due first (the opening balance by its date)', () => {
    expect(oldestDueFirst(ITEMS).map((i) => `${i.type}-${i.id}`)).toEqual(['OPENING_BALANCE-1', 'INVOICE-4', 'INVOICE-3'])
  })

  it('"Répartir automatiquement": 2 700 → opening 500 + I4 2 000 + I3 200 (800 left on I3)', () => {
    const values = autoAllocate(ITEMS, 2700)
    expect(values).toEqual({ 'OPENING_BALANCE-1': 500, 'INVOICE-4': 2000, 'INVOICE-3': 200 })
    expect(summarize(ITEMS, 2700, values)).toEqual({ allocated: 2700, unallocated: 0, rowErrors: [], exceedsPayment: false })
  })

  it('more than everything due: the rest is an advance', () => {
    const values = autoAllocate(ITEMS, 4000)
    expect(values).toEqual({ 'OPENING_BALANCE-1': 500, 'INVOICE-4': 2000, 'INVOICE-3': 1000 })
    expect(summarize(ITEMS, 4000, values).unallocated).toBe(500)
  })

  it('a small payment only touches the oldest; nothing typed = all advance; cents are exact', () => {
    expect(autoAllocate(ITEMS, 0.3)).toEqual({ 'OPENING_BALANCE-1': 0.3, 'INVOICE-4': null, 'INVOICE-3': null })
    expect(autoAllocate(ITEMS, null)).toEqual({ 'OPENING_BALANCE-1': null, 'INVOICE-4': null, 'INVOICE-3': null })
    expect(summarize(ITEMS, 1500, {}).unallocated).toBe(1500)
    expect(summarize(ITEMS, 0.3, { 'OPENING_BALANCE-1': 0.1, 'INVOICE-4': 0.2 }).unallocated).toBe(0)
  })

  it('a row above its remaining and a total above the payment are errors', () => {
    const s = summarize(ITEMS, 1000, { 'INVOICE-3': 1500 })
    expect(s.rowErrors).toEqual(['INVOICE-3'])
    expect(s.exceedsPayment).toBe(true)
    expect(summarize(ITEMS, 1000, { 'INVOICE-3': Number.NaN }).rowErrors).toEqual(['INVOICE-3'])
  })

  it('builds the request (invoiceId / openingBalanceId, rows > 0 only) and reads a draft back', () => {
    const requests = toAllocationRequests(ITEMS, { 'OPENING_BALANCE-1': 500, 'INVOICE-4': 0, 'INVOICE-3': 200 })
    expect(requests).toEqual([{ invoiceId: 3, amount: 200 }, { openingBalanceId: 1, amount: 500 }])
    expect(valuesOfAllocations([{ invoiceId: 3, amount: 200 }, { openingBalanceId: 1, amount: 500 }])).toEqual({
      'INVOICE-3': 200,
      'OPENING_BALANCE-1': 500,
    })
  })
})

describe('cash box logic', () => {
  it('opening: the gap with the balance; closing: counted - expected', () => {
    expect(openingGap(1060, 1060)).toBe(0)
    expect(openingGap(1060, 1000)).toBe(-60)
    expect(openingGap(0, 1000)).toBe(1000)
    expect(openingGap(10, null)).toBeNull()
    expect(closingDifference(1069, 1060)).toBe(-9)
    expect(closingDifference(100.1, 100.3)).toBe(0.2)
    expect(closingDifference(5, Number.NaN)).toBeNull()
  })

  it('only typed movements, not reversed, not a payment, not an adjustment, can be cancelled', () => {
    expect(isCancellable({ kind: 'EXPENSE', reversed: false })).toBe(true)
    expect(isCancellable({ kind: 'TRANSFER_OUT', reversed: false })).toBe(true)
    expect(isCancellable({ kind: 'EXPENSE', reversed: true })).toBe(false)
    expect(isCancellable({ kind: 'PAYMENT_IN', paymentId: 4, reversed: false })).toBe(false)
    expect(isCancellable({ kind: 'OTHER_IN', adjustment: 'OPENING', reversed: false })).toBe(false)
    expect(isCancellable({ kind: 'EXPENSE', reversalOfMovementId: 9, reversed: false })).toBe(false)
  })
})
