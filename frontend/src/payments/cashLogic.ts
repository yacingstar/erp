/**
 * Cash box = real cash (prompt 21): the box balance is the cash in it. Opening proposes the balance; another amount
 * makes an "Écart de caisse (ouverture)"; closing with a difference makes an "Écart de caisse (clôture)".
 * These helpers compute, in cents, what the dialogs show BEFORE the user confirms.
 */
const cents = (value: number) => Math.round(value * 100)

/** opening typed - balance (0 = no adjustment); null when nothing valid is typed */
export function openingGap(balance: number, typed: number | null): number | null {
  if (typed === null || Number.isNaN(typed)) return null
  return (cents(typed) - cents(Math.max(0, balance))) / 100
}

/** counted - expected (negative = cash missing); null when nothing valid is typed */
export function closingDifference(expected: number, counted: number | null): number | null {
  if (counted === null || Number.isNaN(counted)) return null
  return (cents(counted) - cents(expected)) / 100
}

/** Movements a user may cancel: typed ones (expense, other, transfer), not a payment, not reversed, no adjustment. */
export function isCancellable(m: { kind: string; paymentId?: number; reversalOfMovementId?: number; reversed: boolean; adjustment?: string }) {
  return (
    ['EXPENSE', 'OTHER_IN', 'OTHER_OUT', 'TRANSFER_IN', 'TRANSFER_OUT'].includes(m.kind) &&
    m.paymentId === undefined &&
    m.reversalOfMovementId === undefined &&
    !m.reversed &&
    m.adjustment === undefined
  )
}
