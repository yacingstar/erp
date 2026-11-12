import { Alert, App, Button, Card, Form, Input, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { useChangePassword } from '../auth/actions'
import { errorMessage } from '../i18n/errorMessage'

interface ChangePasswordForm {
  currentPassword: string
  newPassword: string
  confirmPassword: string
}

/** Same minimum as the backend (AuthService.PASSWORD_MIN_LENGTH); the backend checks it again. */
const MIN_LENGTH = 8

export default function ChangePasswordPage() {
  const { t } = useTranslation()
  const { message } = App.useApp()
  const [form] = Form.useForm<ChangePasswordForm>()
  const changePassword = useChangePassword()

  const onFinish = (values: ChangePasswordForm) =>
    changePassword.mutate(
      { currentPassword: values.currentPassword, newPassword: values.newPassword },
      {
        onSuccess: () => {
          form.resetFields()
          void message.success(t('changePassword.success'))
        },
      },
    )

  return (
    <Card style={{ maxWidth: 480 }}>
      <Typography.Title level={3}>{t('changePassword.title')}</Typography.Title>

      {changePassword.error && (
        <Alert type="error" showIcon title={errorMessage(t, changePassword.error)} style={{ marginBottom: 16 }} />
      )}

      <Form<ChangePasswordForm> form={form} layout="vertical" requiredMark={false} onFinish={onFinish}>
        <Form.Item
          name="currentPassword"
          label={t('changePassword.current')}
          rules={[{ required: true, message: t('changePassword.required') }]}
        >
          <Input.Password autoComplete="current-password" />
        </Form.Item>
        <Form.Item
          name="newPassword"
          label={t('changePassword.new')}
          dependencies={['currentPassword']}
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
                !value || value !== getFieldValue('currentPassword')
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
        <Button type="primary" htmlType="submit" loading={changePassword.isPending}>
          {t('changePassword.submit')}
        </Button>
      </Form>
    </Card>
  )
}
