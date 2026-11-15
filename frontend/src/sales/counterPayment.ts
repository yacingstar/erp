/** How the counter sale is paid (prompt 21): the methods offered and the cheque fields required. */
import { PAYMENT_METHODS } from './salesDocument'
import type { PaymentMethod } from './types'

export interface ChequeFields {
  number: string
  bank: string
  /** yyyy-MM-dd */
  dueDate: string | null
  drawer: string
}

/** À terme (pay later) only for a chosen customer: the Client comptoir always pays now. */
export function counterMethods(isComptoir: boolean): PaymentMethod[] {
  return isComptoir ? PAYMENT_METHODS.filter((m) => m !== 'TERM') : [...PAYMENT_METHODS]
}

/** The cheque fields still empty (number, bank, due date are required at the counter). */
export function missingChequeFields(c: ChequeFields): ('number' | 'bank' | 'dueDate')[] {
  const missing: ('number' | 'bank' | 'dueDate')[] = []
  if (c.number.trim() === '') missing.push('number')
  if (c.bank.trim() === '') missing.push('bank')
  if (c.dueDate === null) missing.push('dueDate')
  return missing
}
