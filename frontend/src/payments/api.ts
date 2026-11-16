/**
 * Every call of the payments & treasury screens (report 20, PaymentController / TreasuryController /
 * StatementController / OpeningBalanceController). Permissions: payments.view to read payments; payments.receive (IN)
 * / payments.pay (OUT) to write; payments.cancel to cancel / bounce; treasury.view / treasury.edit for accounts and
 * movements; treasury.cash_session for the cash sessions; reports.finance for the aging.
 */
import { useQuery } from '@tanstack/react-query'
import { api } from '../api/client'
import { createCrud } from '../crud/createCrud'
import type { Page } from '../crud/listQuery'
import type {
  AllocationRequest,
  Aging,
  CashAccount,
  CashSession,
  Direction,
  InstrumentItem,
  Movement,
  OpenItems,
  OpeningBalance,
  PartnerType,
  PaymentDetail,
  PaymentListItem,
  PaymentRequest,
  SessionReport,
  Statement,
  TreasuryAccount,
  TreasuryAccountRequest,
} from './types'

const PAYMENTS = '/payments/payments'

/** Everything payments / treasury: invalidated after any write (lists, balances, sessions, statements). */
export const PAYMENTS_KEY = ['payments'] as const
export const TREASURY_KEY = ['treasury'] as const
export const PAYMENT_LIST_KEY = ['payments', 'list'] as const
export const PAYMENT_DETAIL_KEY = ['payments', 'detail'] as const
export const CASH_ACCOUNTS_KEY = ['treasury', 'cash-accounts'] as const

export const paymentsApi = {
  list: (query: string, signal?: AbortSignal) => api.get<Page<PaymentListItem>>(`${PAYMENTS}?${query}`, { signal }),
  get: (id: number, signal?: AbortSignal) => api.get<PaymentDetail>(`${PAYMENTS}/${id}`, { signal }),
  create: (body: PaymentRequest) => api.post<PaymentDetail>(PAYMENTS, body),
  update: (id: number, body: PaymentRequest) => api.put<PaymentDetail>(`${PAYMENTS}/${id}`, body),
  remove: (id: number) => api.delete(`${PAYMENTS}/${id}`),
  validate: (id: number) => api.post<PaymentDetail>(`${PAYMENTS}/${id}/validate`),
  cancel: (id: number, reason: string) => api.post<PaymentDetail>(`${PAYMENTS}/${id}/cancel`, { reason }),
  allocate: (id: number, body: { allocations?: AllocationRequest[]; autoAllocate?: boolean }) =>
    api.post<PaymentDetail>(`${PAYMENTS}/${id}/allocate`, body),
  unallocate: (id: number, allocationIds: number[]) =>
    api.post<PaymentDetail>(`${PAYMENTS}/${id}/unallocate`, { allocationIds }),
  openItems: (partnerType: PartnerType, partnerId: number, signal?: AbortSignal) =>
    api.get<OpenItems>(`/payments/open-items?partnerType=${partnerType}&partnerId=${partnerId}`, { signal }),
  /** what a refund of the partner can pay back: credit notes on over-paid invoices, advances (prompt 24) */
  refundItems: (partnerType: PartnerType, partnerId: number, signal?: AbortSignal) =>
    api.get<OpenItems>(`/payments/refund-items?partnerType=${partnerType}&partnerId=${partnerId}`, { signal }),
  instruments: (query: string, signal?: AbortSignal) =>
    api.get<Page<InstrumentItem>>(`/payments/instruments?${query}`, { signal }),
  deposit: (paymentIds: number[], treasuryAccountId: number) =>
    api.post<PaymentDetail[]>('/payments/instruments/deposit', { paymentIds, treasuryAccountId }),
  clear: (id: number, treasuryAccountId?: number) =>
    api.post<PaymentDetail>(`${PAYMENTS}/${id}/clear`, treasuryAccountId === undefined ? {} : { treasuryAccountId }),
  bounce: (id: number, reason: string) => api.post<PaymentDetail>(`${PAYMENTS}/${id}/bounce`, { reason }),
}

/** Treasury accounts: the shared master-data CRUD (list = an array with the balances). */
export const treasuryAccounts = createCrud<TreasuryAccount, TreasuryAccount, TreasuryAccountRequest>({
  key: ['treasury', 'accounts'],
  basePath: '/treasury/accounts',
})

export const treasuryApi = {
  accounts: (query: string, signal?: AbortSignal) => api.get<TreasuryAccount[]>(`/treasury/accounts?${query}`, { signal }),
  movements: (accountId: number, query: string, signal?: AbortSignal) =>
    api.get<Page<Movement>>(`/treasury/accounts/${accountId}/movements?${query}`, { signal }),
  record: (body: { accountId: number; kind: 'EXPENSE' | 'OTHER_IN' | 'OTHER_OUT'; amount: number; label?: string | null }) =>
    api.post<Movement>('/treasury/movements', body),
  cancelMovement: (id: number, reason: string) =>
    api.post<{ reversals: Movement[] }>(`/treasury/movements/${id}/cancel`, { reason }),
  transfer: (body: { fromAccountId: number; toAccountId: number; amount: number; label?: string | null }) =>
    api.post<{ out: Movement; in: Movement }>('/treasury/transfers', body),
  cashAccounts: (signal?: AbortSignal) => api.get<CashAccount[]>('/treasury/cash-accounts', { signal }),
  /** active BANK / CCP accounts {id, code, name} for a CARD / TRANSFER counter sale (sales.counter is enough) */
  counterBankAccounts: (signal?: AbortSignal) =>
    api.get<{ id: number; code: string; name: string }[]>('/treasury/counter-bank-accounts', { signal }),
  /** openingAmount null = the box balance (no adjustment) */
  openSession: (accountId: number, openingAmount: number | null, notes?: string | null) =>
    api.post<CashSession>('/treasury/cash-sessions', { accountId, openingAmount, notes }),
  sessions: (accountId: number, query: string, signal?: AbortSignal) =>
    api.get<Page<CashSession>>(`/treasury/cash-sessions?accountId=${accountId}&${query}`, { signal }),
  session: (id: number, signal?: AbortSignal) => api.get<SessionReport>(`/treasury/cash-sessions/${id}`, { signal }),
  closeSession: (id: number, countedAmount: number, notes?: string | null) =>
    api.post<CashSession>(`/treasury/cash-sessions/${id}/close`, { countedAmount, notes }),
}

export const statementsApi = {
  statement: (partnerType: PartnerType, partnerId: number, query: string, signal?: AbortSignal) =>
    api.get<Statement>(`/payments/statements/${partnerPath(partnerType)}/${partnerId}?${query}`, { signal }),
  aging: (partnerType: PartnerType, asOf: string | null, signal?: AbortSignal) =>
    api.get<Aging>(`/payments/aging/${partnerPath(partnerType)}${asOf === null ? '' : `?asOf=${asOf}`}`, { signal }),
}

export const openingBalancesApi = {
  of: (partnerType: PartnerType, partnerId: number, signal?: AbortSignal) =>
    api.get<Page<OpeningBalance>>(`/payments/opening-balances?partnerType=${partnerType}&partnerId=${partnerId}`, { signal }),
  create: (body: { customerId?: number; supplierId?: number; balanceDate: string | null; amount: number; notes?: string | null }) =>
    api.post<OpeningBalance>('/payments/opening-balances', body),
  update: (id: number, body: { balanceDate: string | null; amount: number; notes?: string | null }) =>
    api.put<OpeningBalance>(`/payments/opening-balances/${id}`, body),
  remove: (id: number) => api.delete(`/payments/opening-balances/${id}`),
}

export function partnerPath(partnerType: PartnerType): 'customers' | 'suppliers' {
  return partnerType === 'CUSTOMER' ? 'customers' : 'suppliers'
}

/** The user's cash boxes with their open session (the counter screen and the Caisses screen). */
export function useCashAccounts(enabled = true) {
  return useQuery({
    queryKey: CASH_ACCOUNTS_KEY,
    queryFn: ({ signal }) => treasuryApi.cashAccounts(signal),
    enabled,
    staleTime: 5_000,
  })
}

/**
 * The bank accounts the counter screen offers for a card / transfer sale. Its own endpoint (sales.counter): a cashier
 * has no treasury.view, so the full account list is not readable for them (report 21).
 */
export function useCounterBankAccounts(enabled = true) {
  return useQuery({
    queryKey: ['treasury', 'counter-bank-accounts'],
    queryFn: ({ signal }) => treasuryApi.counterBankAccounts(signal),
    enabled,
    staleTime: 30_000,
  })
}

/** Active accounts of some kinds (for an account select: CASH for cash, BANK / CCP for transfers...). */
export function useActiveAccounts(enabled = true) {
  return useQuery({
    queryKey: ['treasury', 'accounts', 'active'],
    queryFn: ({ signal }) => treasuryApi.accounts('status=active', signal),
    enabled,
    staleTime: 30_000,
  })
}

/** URL segment of each direction: Encaissements / Décaissements. */
export const KIND_OF_DIRECTION: Record<Direction, 'receipts' | 'disbursements'> = { IN: 'receipts', OUT: 'disbursements' }

export const DIRECTION_OF_KIND: Record<string, Direction | undefined> = {
  receipts: 'IN',
  disbursements: 'OUT',
  // refunds (prompt 24): money paid back to a customer (OUT), received back from a supplier (IN)
  'customer-refunds': 'OUT',
  'supplier-refunds': 'IN',
}

/** The partner of a refund kind of URL (the other kinds: CUSTOMER for IN, SUPPLIER for OUT). */
export const REFUND_PARTNER_OF_KIND: Record<string, PartnerType | undefined> = {
  'customer-refunds': 'CUSTOMER',
  'supplier-refunds': 'SUPPLIER',
}

/** A refund: to a customer or from a supplier. */
export function refundPath(partnerType: PartnerType, id: number | 'new' = 'new'): string {
  return `/app/payments/${partnerType === 'CUSTOMER' ? 'customer-refunds' : 'supplier-refunds'}/${id}`
}

/** A refund goes the other way: OUT to a customer, IN from a supplier. */
export const isRefundOf = (direction: Direction, partnerType: PartnerType) =>
  partnerType === 'CUSTOMER' ? direction === 'OUT' : direction === 'IN'

export function paymentPath(direction: Direction, id: number | 'new', query?: Record<string, string | number>): string {
  const search = query === undefined ? '' : `?${new URLSearchParams(Object.entries(query).map(([k, v]) => [k, String(v)]))}`
  return `/app/payments/${KIND_OF_DIRECTION[direction]}/${id}${search}`
}

export function statementPath(partnerType: PartnerType, partnerId: number): string {
  return `/app/payments/statements?partnerType=${partnerType}&partnerId=${partnerId}`
}

/** Permission to write a payment of this direction. */
export const writePermission = (direction: Direction) => (direction === 'IN' ? 'payments.receive' : 'payments.pay')
