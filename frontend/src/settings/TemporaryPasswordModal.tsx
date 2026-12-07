import { Alert, App, Button, Flex, Modal, Typography } from 'antd'
import { useTranslation } from 'react-i18next'

export interface TemporaryPassword {
  /** whose password it is */
  name: string
  /** the login to give with it (phone or e-mail) */
  login: string | null
  password: string
  /** created = new user; reset = new password of an existing user */
  kind: 'created' | 'reset'
}

/**
 * The temporary password of a user, shown ONCE (the server keeps only its hash): big, copyable, with a clear warning.
 * Closing the dialog forgets it.
 */
export function TemporaryPasswordModal({ value, onClose }: { value: TemporaryPassword | null; onClose: () => void }) {
  const { t } = useTranslation()
  const { message } = App.useApp()

  async function copy() {
    if (value === null) return
    try {
      await navigator.clipboard.writeText(value.password)
      void message.success(t('users.password.copied'))
    } catch {
      void message.error(t('users.password.copyFailed'))
    }
  }

  return (
    <Modal
      open={value !== null}
      title={t(value?.kind === 'reset' ? 'users.password.resetTitle' : 'users.password.createdTitle')}
      onCancel={onClose}
      maskClosable={false}
      footer={
        <Button type="primary" onClick={onClose}>
          {t('users.password.done')}
        </Button>
      }
      destroyOnHidden
    >
      {value !== null && (
        <Flex vertical gap={16}>
          <Typography.Text>{t('users.password.intro', { name: value.name })}</Typography.Text>
          {value.login !== null && (
            <Typography.Text>
              {t('users.password.login')}{t('common.colon')}<Typography.Text strong>{value.login}</Typography.Text>
            </Typography.Text>
          )}
          <Flex align="center" gap={12} wrap>
            <Typography.Text
              code
              copyable={false}
              data-testid="temporary-password"
              style={{ fontSize: 22, letterSpacing: 2, direction: 'ltr' }}
            >
              {value.password}
            </Typography.Text>
            <Button onClick={() => void copy()}>{t('users.password.copy')}</Button>
          </Flex>
          <Alert type="warning" showIcon title={t('users.password.warning')} />
        </Flex>
      )}
    </Modal>
  )
}
