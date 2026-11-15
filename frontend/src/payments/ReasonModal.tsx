import { Form, Input, Modal, Typography } from 'antd'
import { useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { LIMITS, maxLength, required } from '../crud/rules'

/**
 * A confirmation that needs a reason (cancel a payment / a movement, cheque "Impayé"). `onConfirm` returns false
 * when the server refused (the dialog stays open, the caller shows the error).
 */
export function ReasonModal(props: {
  open: boolean
  title: string
  okText: string
  text?: ReactNode
  reasonLabel?: string
  onConfirm: (reason: string) => Promise<boolean>
  onClose: () => void
}) {
  const { t } = useTranslation()
  const [form] = Form.useForm<{ reason: string }>()
  const [busy, setBusy] = useState(false)
  return (
    <Modal
      open={props.open}
      title={props.title}
      okText={props.okText}
      okButtonProps={{ danger: true }}
      cancelText={t('common.close')}
      confirmLoading={busy}
      onCancel={props.onClose}
      onOk={() => form.submit()}
      destroyOnHidden
    >
      {props.text !== undefined && <Typography.Paragraph>{props.text}</Typography.Paragraph>}
      <Form
        form={form}
        layout="vertical"
        preserve={false}
        onFinish={async ({ reason }) => {
          setBusy(true)
          try {
            if (await props.onConfirm(reason)) props.onClose()
          } finally {
            setBusy(false)
          }
        }}
      >
        <Form.Item name="reason" label={props.reasonLabel ?? t('documents.actions.cancelReason')} rules={[required(t), maxLength(t, LIMITS.TEXT)]}>
          <Input.TextArea autoSize={{ minRows: 2, maxRows: 5 }} />
        </Form.Item>
      </Form>
    </Modal>
  )
}
