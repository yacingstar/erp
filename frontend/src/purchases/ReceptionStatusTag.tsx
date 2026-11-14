import { Tag } from 'antd'
import { useTranslation } from 'react-i18next'
import type { ReceptionStatus } from './types'

const COLORS: Record<ReceptionStatus, string> = {
  NOT_RECEIVED: 'default',
  PARTIALLY_RECEIVED: 'orange',
  FULLY_RECEIVED: 'cyan',
}

/** Validated orders: non reçue / partielle / reçue. */
export function ReceptionStatusTag({ status }: { status: ReceptionStatus }) {
  const { t } = useTranslation()
  return <Tag color={COLORS[status]}>{t(`purchases.receptionStatus.${status}`)}</Tag>
}
