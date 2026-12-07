import { useSession } from '../auth/session'
import { useActiveAccounts, useCashAccounts } from './api'
import type { AccountKind, Direction, PaymentMethodCode } from './types'
import { codeAndName } from '../i18n/systemLabels'

export interface AccountOption {
  value: number
  label: string
  kind: AccountKind
}

/**
 * Which accounts fit a payment method (the backend's PaymentRules):
 *   CASH → a cash box; TRANSFER / CARD → BANK or CCP; CHEQUE / TRAITE received → none (chosen at the deposit);
 *   CHEQUE / TRAITE paid → optional BANK / CCP.
 */
export function kindsFor(method: PaymentMethodCode | undefined, direction: Direction): AccountKind[] {
  if (method === 'CASH') return ['CASH']
  if (method === 'TRANSFER' || method === 'CARD') return ['BANK', 'CCP']
  return direction === 'OUT' ? ['BANK', 'CCP'] : []
}

/**
 * The active accounts the user may choose: all of them with treasury.view, else (a cashier) only the cash boxes of
 * the user's depots (GET /treasury/cash-accounts).
 */
export function useAccountOptions(): { options: AccountOption[]; loading: boolean } {
  const { hasPermission } = useSession()
  const canView = hasPermission('treasury.view')
  const all = useActiveAccounts(canView)
  const cash = useCashAccounts(!canView && hasPermission('treasury.cash_session'))
  if (canView) {
    return {
      options: (all.data ?? []).map((a) => ({ value: a.id, label: codeAndName('account', a), kind: a.kind })),
      loading: all.isFetching,
    }
  }
  return {
    options: (cash.data ?? []).map((a) => ({ value: a.id, label: codeAndName('account', a), kind: 'CASH' as const })),
    loading: cash.isFetching,
  }
}
