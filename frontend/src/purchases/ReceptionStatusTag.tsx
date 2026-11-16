import { Tag } from 'antd'
import { useTranslation } from 'react-i18next'
import type { ReceptionStatus } from './types'

const COLORS: Record<ReceptionStatus, string> = {
  NOT_RECEIVED: 'default',
  PARTIALLY_RECEIVED: 'orange',
  FULLY_RECEIVED: 'cyan',
  CLOSED: 'purple',
}

/** Validated orders: non reçue / partielle / reçue / soldée (the remaining quantity was closed, V22). */
export function ReceptionStatusTag({ status }: { status: ReceptionStatus }) {
  const { t } = useTranslation()
  return <Tag color={COLORS[status]}>{t(`purchases.receptionStatus.${status}`)}</Tag>
}
