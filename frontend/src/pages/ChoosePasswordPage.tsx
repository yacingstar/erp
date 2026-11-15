import { useQueryClient } from '@tanstack/react-query'
import { Alert, Button, Card, Flex, Form, Input, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { useLocation, useNavigate } from 'react-router'
import { getMe } from '../api/auth'
import { useChangePassword, useLogout } from '../auth/actions'
import { safeReturnPath } from '../auth/returnTo'
import { ME_KEY, useSession } from '../auth/session'
import { LanguageSwitch } from '../components/LanguageSwitch'
import { errorMessage } from '../i18n/errorMessage'

interface ChoosePasswordForm {
  temporaryPassword: string
  newPassword: string
  confirmPassword: string
}

/** Same minimum as the backend (AuthService.PASSWORD_MIN_LENGTH); the backend checks it again. */
const MIN_LENGTH = 8

/**
 * First login with a temporary password (given by a manager): the user must choose their own before anything else
 * (RequireSession sends every other URL here; the backend answers 403 PASSWORD_CHANGE_REQUIRED to other calls).
 * Uses the normal change-password call: the temporary password is the "current" one. Afterwards `me` is read again
 * (mustChangePassword false) and the user goes on to the page first asked, or picks a company.
 */
export default function ChoosePasswordPage() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const location = useLocation()
  const queryClient = useQueryClient()
  const { me } = useSession()
  const [form] = Form.useForm<ChoosePasswordForm>()
  const changePassword = useChangePassword()
  const logout = useLogout()

  const onFinish = (values: ChoosePasswordForm) =>
    changePassword.mutate(
      { currentPassword: values.temporaryPassword, newPassword: values.newPassword },
      {
        onSuccess: async () => {
          const fresh = await getMe()
          queryClient.setQueryData(ME_KEY, fresh)
          const from = safeReturnPath(location.state)
          void navigate(fresh?.currentCompany ? (from ?? '/app') : '/select-company', {
            replace: true,
            state: from === null ? undefined : { from },
          })
        },
      },
    )

  return (
    <Flex vertical align="center" justify="center" gap={16} style={{ minHeight: '100vh', padding: 16 }}>
      <LanguageSwitch />
      <Card style={{ width: '100%', maxWidth: 440 }}>
        <Typography.Title level={3}>{t('choosePassword.title')}</Typography.Title>
        <Typography.Paragraph type="secondary">
          {t('choosePassword.subtitle', { name: me.user.fullName })}
        </Typography.Paragraph>

        {changePassword.error && (
          <Alert type="error" showIcon title={errorMessage(t, changePassword.error)} style={{ marginBottom: 16 }} />
        )}

        <Form<ChoosePasswordForm> form={form} layout="vertical" requiredMark={false} onFinish={onFinish}>
          <Form.Item
            name="temporaryPassword"
            label={t('choosePassword.temporary')}
            rules={[{ required: true, message: t('changePassword.required') }]}
          >
            <Input.Password autoComplete="current-password" autoFocus />
          </Form.Item>
          <Form.Item
            name="newPassword"
            label={t('changePassword.new')}
            dependencies={['temporaryPassword']}
            rules={[
              { required: true, message: t('changePassword.required') },
              {
                validator: (_, value?: string) =>
                  !value || [...value].length >= MIN_LENGTH
                    ? Promise.resolve()
                    : Promise.reject(new Error(t('changePassword.minLength', { min: MIN_LENGTH }))),
              },
              ({ getFieldValue }) => ({
                validator: (_, value?: string) =>
                  !value || value !== getFieldValue('temporaryPassword')
                    ? Promise.resolve()
                    : Promise.reject(new Error(t('changePassword.sameAsCurrent'))),
              }),
            ]}
          >
            <Input.Password autoComplete="new-password" />
          </Form.Item>
          <Form.Item
            name="confirmPassword"
            label={t('changePassword.confirm')}
            dependencies={['newPassword']}
            rules={[
              { required: true, message: t('changePassword.required') },
              ({ getFieldValue }) => ({
                validator: (_, value?: string) =>
                  !value || value === getFieldValue('newPassword')
                    ? Promise.resolve()
                    : Promise.reject(new Error(t('changePassword.mismatch'))),
              }),
            ]}
          >
            <Input.Password autoComplete="new-password" />
          </Form.Item>
          <Flex gap={8} justify="space-between">
            <Button
              onClick={() => logout.mutate(undefined, { onSettled: () => void navigate('/login', { replace: true }) })}
              loading={logout.isPending}
            >
              {t('header.logout')}
            </Button>
            <Button type="primary" htmlType="submit" loading={changePassword.isPending}>
              {t('choosePassword.submit')}
            </Button>
          </Flex>
        </Form>
      </Card>
    </Flex>
  )
}
