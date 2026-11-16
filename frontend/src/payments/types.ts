/**
 * JSON shapes of /api/payments and /api/treasury (backend PaymentDto, TreasuryDto, StatementDto, OpeningBalanceDto;
 * reports 20 / 21). Amounts come as JSON numbers, always in the document / account currency (DZD in v1).
 */
import type { DocumentStatus } from '../documents/types'

export type Direction = 'IN' | 'OUT'
export type PaymentMethodCode = 'CASH' | 'CHEQUE' | 'TRAITE' | 'TRANSFER' | 'CARD'
export type InstrumentStatus = 'IN_HAND' | 'DEPOSITED' | 'CLEARED' | 'BOUNCED'
export type PartnerType = 'CUSTOMER' | 'SUPPLIER'
export type AccountKind = 'CASH' | 'BANK' | 'CCP'
export type MovementKind = 'PAYMENT_IN' | 'PAYMENT_OUT' | 'TRANSFER_IN' | 'TRANSFER_OUT' | 'EXPENSE' | 'OTHER_IN' | 'OTHER_OUT'
export type PaidStatus = 'UNPAID' | 'PARTIAL' | 'PAID'

export const PAYMENT_METHOD_CODES: PaymentMethodCode[] = ['CASH', 'CHEQUE', 'TRAITE', 'TRANSFER', 'CARD']

/** CHEQUE / TRAITE: number, bank (and due date for a traite); no account before the deposit. */
export const isInstrumentMethod = (method: PaymentMethodCode | undefined) => method === 'CHEQUE' || method === 'TRAITE'

// ---------- payments ----------

export interface PaymentListItem {
  id: number
  direction: Direction
  status: DocumentStatus
  number?: string
  paymentDate: string
  method: PaymentMethodCode
  amount: number
  currency: string
  partnerId: number
  partnerCode: string
  partnerName: string
  treasuryAccountId?: number
  instrumentNumber?: string
  instrumentDueDate?: string
  instrumentStatus?: InstrumentStatus
  allocated: number
  unallocated: number
  createdAt: string
}

export interface PaymentPartner {
  type: PartnerType
  id: number
  code: string
  name: string
}

export interface AccountRef {
  id: number
  code: string
  name: string
  kind: AccountKind
}

export interface Instrument {
  number?: string
  bank?: string
  dueDate?: string
  drawerName?: string
  status: InstrumentStatus
  depositedAt?: string
  clearedAt?: string
  bouncedAt?: string
  bounceReason?: string
}

export interface PaymentAllocation {
  id: number
  /** CREDIT_NOTE / ADVANCE: the targets of a refund (prompt 24) */
  targetType: 'INVOICE' | 'OPENING_BALANCE' | 'CREDIT_NOTE' | 'ADVANCE'
  invoiceId?: number
  openingBalanceId?: number
  creditNoteId?: number
  /** ADVANCE: the payment whose advance this refund pays back */
  refundedPaymentId?: number
  number?: string
  supplierInvoiceNumber?: string
  docDate?: string
  dueDate?: string
  amount: number
}

export interface MovementRef {
  id: number
  accountId: number
  kind: MovementKind
  amount: number
  movementDate: string
  cashSessionId?: number
  reversalOfMovementId?: number
}

export interface PaymentDetail {
  id: number
  direction: Direction
  status: DocumentStatus
  number?: string
  paymentDate: string
  method: PaymentMethodCode
  amount: number
  currency: string
  partner: PaymentPartner
  treasuryAccount?: AccountRef
  instrument?: Instrument
  allocations: PaymentAllocation[]
  allocated: number
  unallocated: number
  counts: boolean
  movements: MovementRef[]
  notes?: string
  validatedAt?: string
  cancelledAt?: string
  cancelReason?: string
  createdAt: string
  updatedAt: string
  /** optimistic locking (V22): sent back by the PUT; another value = 409 STALE_VERSION */
  version: number
  /** a refund: money paid back to a customer (OUT) / received back from a supplier (IN) */
  refund?: boolean
  /** counting refunds that paid back part of this payment's advance */
  refunded?: number
}

export interface AllocationRequest {
  invoiceId?: number | null
  openingBalanceId?: number | null
  /** refunds only */
  creditNoteId?: number | null
  refundedPaymentId?: number | null
  amount: number
}

/** PUT = the whole draft, allocations included. */
export interface PaymentRequest {
  direction: Direction
  customerId?: number | null
  supplierId?: number | null
  paymentDate?: string | null
  method: PaymentMethodCode
  amount: number
  treasuryAccountId?: number | null
  instrumentNumber?: string | null
  instrumentBank?: string | null
  instrumentDueDate?: string | null
  drawerName?: string | null
  notes?: string | null
  allocations: AllocationRequest[]
  autoAllocate?: boolean
  /** PUT: the version of the loaded draft (V22) */
  version?: number
}

/** Something the partner still has to pay, oldest due first (GET /payments/open-items). */
export interface OpenItem {
  /** CREDIT_NOTE / ADVANCE: what a refund can pay back (GET /payments/refund-items) */
  type: 'INVOICE' | 'OPENING_BALANCE' | 'CREDIT_NOTE' | 'ADVANCE'
  id: number
  number?: string
  supplierInvoiceNumber?: string
  docDate?: string
  dueDate?: string
  total: number
  credited: number
  paid: number
  remaining: number
}

export interface OpenItems {
  partnerType: PartnerType
  partnerId: number
  items: OpenItem[]
  totalRemaining: number
  advances: number
}

/** One cheque / traite of the portfolio. */
export interface InstrumentItem {
  id: number
  direction: Direction
  number?: string
  method: 'CHEQUE' | 'TRAITE'
  paymentDate: string
  amount: number
  partnerId: number
  partnerName: string
  instrumentNumber?: string
  instrumentBank?: string
  instrumentDueDate?: string
  drawerName?: string
  instrumentStatus: InstrumentStatus
  treasuryAccountId?: number
  depositedAt?: string
  clearedAt?: string
  bouncedAt?: string
}

// ---------- treasury ----------

export interface TreasuryAccount {
  id: number
  code: string
  name: string
  kind: AccountKind
  depotId?: number
  depotCode?: string
  bankName?: string
  accountNumber?: string
  currency: string
  active: boolean
  /** sum of its movements (a cash box: the cash in it) */
  balance: number
  openSessionId?: number
  createdAt: string
  updatedAt: string
}

export interface TreasuryAccountRequest {
  code: string
  name: string
  kind: AccountKind
  depotId?: number | null
  bankName?: string | null
  accountNumber?: string | null
}

export interface Movement {
  id: number
  accountId: number
  accountCode: string
  movementDate: string
  kind: MovementKind
  amount: number
  label?: string
  paymentId?: number
  paymentNumber?: string
  cashSessionId?: number
  reversalOfMovementId?: number
  transferCounterpartId?: number
  createdBy?: number
  /** cancelled: its reversal row exists */
  reversed: boolean
  /** the "Écart de caisse" of a session (opening / closing) */
  adjustment?: 'OPENING' | 'CLOSING'
}

export interface CashSession {
  id: number
  accountId: number
  accountCode: string
  accountName: string
  depotId?: number
  status: 'OPEN' | 'CLOSED'
  openedAt: string
  openedBy?: number
  openingAmount: number
  /** OPEN: so far; CLOSED: frozen */
  expectedAmount: number
  closedAt?: string
  closedBy?: number
  countedAmount?: number
  difference?: number
  notes?: string
  openingAdjustment?: number
  closingAdjustment?: number
}

export interface SessionReport {
  session: CashSession
  byKind: { kind: MovementKind; count: number; total: number }[]
  movementsTotal: number
  cashSales: { count: number; total: number }
  movements: Movement[]
}

/** GET /treasury/cash-accounts: a cash box of the user, its balance (proposed opening amount), its open session. */
export interface CashAccount {
  id: number
  code: string
  name: string
  depotId: number
  depotCode: string
  balance: number
  openSession?: CashSession
}

// ---------- statements, aging, opening balances ----------

export type StatementLineKind = 'OPENING_BALANCE' | 'INVOICE' | 'CREDIT_NOTE' | 'PAYMENT' | 'BOUNCE' | 'CANCELLATION'

export interface StatementLine {
  date: string
  kind: StatementLineKind
  documentId: number
  number?: string
  reference?: string
  method?: PaymentMethodCode
  debit?: number
  credit?: number
  amount: number
  balance: number
}

export interface Statement {
  partnerType: PartnerType
  partnerId: number
  partnerCode: string
  partnerName: string
  from?: string | null
  to?: string | null
  currency: string
  openingBalance: number
  lines: StatementLine[]
  totalDebit: number
  totalCredit: number
  closingBalance: number
}

export interface AgingRow {
  partnerId?: number
  partnerCode?: string
  partnerName?: string
  notDue: number
  days0to30: number
  days31to60: number
  days61to90: number
  over90: number
  totalDue: number
  credits: number
  balance: number
}

export interface Aging {
  partnerType: PartnerType
  asOf: string
  rows: AgingRow[]
  totals: AgingRow
}

export interface OpeningBalance {
  id: number
  partnerType: PartnerType
  customerId?: number
  supplierId?: number
  partnerCode: string
  partnerName: string
  balanceDate: string
  amount: number
  currency: string
  allocated: number
  remaining: number
  notes?: string
}

/** settlement of a validated sales / supplier invoice (report 20). */
export interface Settlement {
  creditedTtc: number
  paid: number
  remainingTtc: number
  status: PaidStatus
}
