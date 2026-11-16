/**
 * The allocation table of a payment, as pure functions (tested in allocation.test.ts):
 *  - one row per open item of the partner (its invoices and its opening balance) with what remains to pay;
 *  - the user types an amount per row, or "Répartir automatiquement" = oldest due first (the server's rule:
 *    an opening balance's due date = its balance date), never more than the row's remaining nor the payment;
 *  - what is not allocated is an ADVANCE of the partner (avance), shown clearly.
 * All the sums are made in cents (integers): 0.1 + 0.2 must give 0.30, not 0.30000000000000004.
 */
import type { AllocationRequest, OpenItem } from './types'

/** The amount typed per row: key = `${type}-${id}`; null / missing = nothing on that row. */
export type AllocationValues = Record<string, number | null>

export const itemKey = (item: Pick<OpenItem, 'type' | 'id'>) => `${item.type}-${item.id}`

const cents = (value: number) => Math.round(value * 100)
const fromCents = (value: number) => value / 100

/** Oldest due first: due date (an opening balance: its date), then document date, then the opening balance first. */
export function oldestDueFirst(items: readonly OpenItem[]): OpenItem[] {
  const due = (i: OpenItem) => i.dueDate ?? i.docDate ?? ''
  return [...items].sort(
    (a, b) =>
      due(a).localeCompare(due(b)) ||
      (a.docDate ?? '').localeCompare(b.docDate ?? '') ||
      (a.type === b.type ? a.id - b.id : a.type === 'OPENING_BALANCE' ? -1 : 1),
  )
}

/** "Répartir automatiquement": the amount over the items, oldest due first, each up to its remaining. */
export function autoAllocate(items: readonly OpenItem[], amount: number | null): AllocationValues {
  let left = amount === null || Number.isNaN(amount) ? 0 : Math.max(0, cents(amount))
  const values: AllocationValues = {}
  for (const item of oldestDueFirst(items)) {
    const remaining = Math.max(0, cents(item.remaining))
    const take = Math.min(left, remaining)
    values[itemKey(item)] = take > 0 ? fromCents(take) : null
    left -= take
  }
  return values
}

export interface AllocationSummary {
  /** sum of the typed amounts */
  allocated: number
  /** payment - allocated: the advance (0 when everything is allocated; negative = too much allocated) */
  unallocated: number
  /** keys of rows above their remaining (or not a valid amount) */
  rowErrors: string[]
  /** the typed amounts add up to more than the payment */
  exceedsPayment: boolean
}

export function summarize(items: readonly OpenItem[], amount: number | null, values: AllocationValues): AllocationSummary {
  let allocated = 0
  const rowErrors: string[] = []
  for (const item of items) {
    const value = values[itemKey(item)]
    if (value === null || value === undefined) continue
    if (Number.isNaN(value) || value < 0 || cents(value) > cents(item.remaining)) rowErrors.push(itemKey(item))
    if (!Number.isNaN(value)) allocated += cents(value)
  }
  const paid = amount === null || Number.isNaN(amount) ? 0 : cents(amount)
  return {
    allocated: fromCents(allocated),
    unallocated: fromCents(paid - allocated),
    rowErrors,
    exceedsPayment: allocated > paid,
  }
}

/** The request lines: one per row with an amount > 0. */
export function toAllocationRequests(items: readonly OpenItem[], values: AllocationValues): AllocationRequest[] {
  return items.flatMap((item): AllocationRequest[] => {
    const value = values[itemKey(item)]
    if (value === null || value === undefined || Number.isNaN(value) || cents(value) <= 0) return []
    switch (item.type) {
      case 'INVOICE':
        return [{ invoiceId: item.id, amount: value }]
      case 'CREDIT_NOTE':
        return [{ creditNoteId: item.id, amount: value }]
      case 'ADVANCE':
        return [{ refundedPaymentId: item.id, amount: value }]
      default:
        return [{ openingBalanceId: item.id, amount: value }]
    }
  })
}

/**
 * The open items of the screen for a DRAFT being edited: the server's open items count nothing for a draft (its
 * allocations pay nothing yet), so they are the right "remaining". Items the draft allocates but that are no longer
 * open (paid meanwhile by another payment) are added with remaining 0 so the user sees them and the save explains.
 */
export function valuesOfAllocations(
  allocations: readonly {
    invoiceId?: number
    openingBalanceId?: number
    creditNoteId?: number
    refundedPaymentId?: number
    amount: number
  }[],
): AllocationValues {
  const values: AllocationValues = {}
  for (const a of allocations) {
    const key =
      a.invoiceId !== undefined
        ? `INVOICE-${a.invoiceId}`
        : a.creditNoteId !== undefined
          ? `CREDIT_NOTE-${a.creditNoteId}`
          : a.refundedPaymentId !== undefined
            ? `ADVANCE-${a.refundedPaymentId}`
            : `OPENING_BALANCE-${a.openingBalanceId}`
    values[key] = fromCents(cents(values[key] ?? 0) + cents(a.amount))
  }
  return values
}
