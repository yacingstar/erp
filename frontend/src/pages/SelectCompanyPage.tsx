import { Alert, Button, Card, Empty, Flex, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { useLocation, useNavigate } from 'react-router'
import { useLogout, useSelectCompany } from '../auth/actions'
import { safeReturnPath } from '../auth/returnTo'
import { useSession } from '../auth/session'
import { LanguageSwitch } from '../components/LanguageSwitch'
import { errorMessage } from '../i18n/errorMessage'
import { companyName } from '../layout/companyName'

/** The companies the user may work in; picking one opens /app (or the /app URL first asked) in that company. */
export default function SelectCompanyPage() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const location = useLocation()
  const { me } = useSession()
  const selectCompany = useSelectCompany()
  const logout = useLogout()

  return (
    <Flex vertical align="center" justify="center" gap={16} style={{ minHeight: '100vh', padding: 16 }}>
      <LanguageSwitch />
      <Card style={{ width: '100%', maxWidth: 480 }}>
        <Typography.Title level={3}>{t('selectCompany.title')}</Typography.Title>
        <Typography.Paragraph type="secondary">{t('selectCompany.subtitle')}</Typography.Paragraph>

        {selectCompany.error && (
          <Alert type="error" showIcon title={errorMessage(t, selectCompany.error)} style={{ marginBottom: 16 }} />
        )}

        {me.companies.length === 0 ? (
          <Empty description={t('selectCompany.empty')} />
        ) : (
          <Flex vertical gap={8}>
            {me.companies.map((company) => (
              <Button
                key={company.id}
                size="large"
                block
                loading={selectCompany.isPending && selectCompany.variables === company.id}
                disabled={selectCompany.isPending}
                onClick={() => selectCompany.mutate(company.id, { onSuccess: () => void navigate(safeReturnPath(location.state) ?? '/app', { replace: true }),
                })}
              >
                {companyName(company)}
              </Button>
            ))}
          </Flex>
        )}

        <Button
          type="link"
          style={{ marginTop: 16, paddingInline: 0 }}
          loading={logout.isPending}
          onClick={() => logout.mutate(undefined, { onSettled: () => void navigate('/login', { replace: true }) })}
        >
          {t('common.logout')}
        </Button>
      </Card>
    </Flex>
  )
}
