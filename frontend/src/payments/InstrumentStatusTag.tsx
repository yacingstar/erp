import { Tag } from 'antd'
import { useTranslation } from 'react-i18next'
import type { InstrumentStatus, PaidStatus } from './types'

const INSTRUMENT_COLORS: Record<InstrumentStatus, string> = { IN_HAND: 'blue', DEPOSITED: 'cyan', CLEARED: 'green', BOUNCED: 'red' }

/** En portefeuille / Remis en banque / Encaissé / Impayé. */
export function InstrumentStatusTag({ status }: { status: InstrumentStatus }) {
  const { t } = useTranslation()
  return <Tag color={INSTRUMENT_COLORS[status]}>{t(`payments.instrumentStatus.${status}`)}</Tag>
}

const PAID_COLORS: Record<PaidStatus, string> = { UNPAID: 'red', PARTIAL: 'orange', PAID: 'green' }

/** Non payée / Partielle / Payée (validated invoices). */
export function PaidStatusTag({ status }: { status: PaidStatus | undefined | null }) {
  const { t } = useTranslation()
  if (status === undefined || status === null) return null
  return (
    <Tag color={PAID_COLORS[status]} data-testid="paid-status">
      {t(`payments.paidStatus.${status}`)}
    </Tag>
  )
}
