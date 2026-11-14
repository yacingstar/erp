import { Tag } from 'antd'
import { useTranslation } from 'react-i18next'
import type { DocumentStatus } from './types'

const COLORS: Record<DocumentStatus, string> = { DRAFT: 'gold', VALIDATED: 'green', CANCELLED: 'red' }

/** Brouillon / Validé / Annulé. */
export function DocumentStatusTag({ status }: { status: DocumentStatus }) {
  const { t } = useTranslation()
  return <Tag color={COLORS[status]}>{t(`documents.status.${status}`)}</Tag>
}
