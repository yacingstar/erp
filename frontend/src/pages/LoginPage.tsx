import { Alert, Button, Card, Flex, Form, Input, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { Navigate, useLocation } from 'react-router'
import { useLogin } from '../auth/actions'
import { safeReturnPath } from '../auth/returnTo'
import { useAuth } from '../auth/session'
import { FullPageSpin } from '../components/FullPageSpin'
import { LanguageSwitch } from '../components/LanguageSwitch'
import { errorMessage } from '../i18n/errorMessage'

interface LoginForm {
  login: string
  password: string
}

/**
 * Phone or email + password. After a good login the new `me` is in the cache, this page re-renders and the
 * <Navigate> below sends the user on: no company yet -> /select-company, else the /app URL the user first tried to
 * open (router state `from`, see returnTo.ts), else /app.
 */
export default function LoginPage() {
  const { t } = useTranslation()
  const location = useLocation()
  const { me, isPending } = useAuth()
  const login = useLogin()

  if (isPending) return <FullPageSpin />
  if (me !== null) {
    const from = safeReturnPath(location.state)
    return me.currentCompany ? (
      <Navigate to={from ?? '/app'} replace />
    ) : (
      <Navigate to="/select-company" replace state={from === null ? undefined : { from }} />
    )
  }

  return (
    <Flex vertical align="center" justify="center" gap={16} style={{ minHeight: '100vh', padding: 16 }}>
      <LanguageSwitch />
      <Card style={{ width: '100%', maxWidth: 400 }}>
        <Typography.Title level={3}>{t('login.title')}</Typography.Title>
        <Typography.Paragraph type="secondary">{t('login.subtitle')}</Typography.Paragraph>

        {login.error && (
          <Alert type="error" showIcon title={errorMessage(t, login.error)} style={{ marginBottom: 16 }} />
        )}

        <Form<LoginForm> layout="vertical" requiredMark={false} onFinish={(values) => login.mutate(values)}>
          <Form.Item
            name="login"
            label={t('login.login')}
            rules={[{ required: true, whitespace: true, message: t('login.loginRequired') }]}
          >
            <Input autoComplete="username" autoFocus placeholder={t('login.loginPlaceholder')} />
          </Form.Item>
          <Form.Item
            name="password"
            label={t('login.password')}
            rules={[{ required: true, message: t('login.passwordRequired') }]}
          >
            <Input.Password autoComplete="current-password" />
          </Form.Item>
          <Button type="primary" htmlType="submit" block loading={login.isPending}>
            {t('login.submit')}
          </Button>
        </Form>
      </Card>
    </Flex>
  )
}
