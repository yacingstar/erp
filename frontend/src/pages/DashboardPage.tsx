import { Card, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { useSession } from '../auth/session'
import { companyName } from '../layout/companyName'

export default function DashboardPage() {
  const { t } = useTranslation()
  const { me } = useSession()

  return (
    <Card>
      <Typography.Title level={3}>{t('dashboard.welcome', { name: me.user.fullName })}</Typography.Title>
      {me.currentCompany && (
        <Typography.Paragraph>{t('dashboard.company', { company: companyName(me.currentCompany) })}</Typography.Paragraph>
      )}
      <Typography.Paragraph type="secondary">{t('dashboard.tenant', { tenant: me.tenant.name })}</Typography.Paragraph>
    </Card>
  )
}
