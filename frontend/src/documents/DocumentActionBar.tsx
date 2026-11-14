import { App, Button, Flex, Form, Input, Modal, Typography } from 'antd'
import { useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { LIMITS, maxLength, required } from '../crud/rules'
import { TotalsPanel, type TotalsView } from './TotalsPanel'
import type { DocumentStatus } from './types'

export interface DocumentPermissions {
  /** save / delete the draft */
  edit: boolean
  validate: boolean
  /** cancel a validated document (only some types can be cancelled) */
  cancel: boolean
}

export interface DocumentActionBarProps {
  /** null = a new document, not saved yet */
  status: DocumentStatus | null
  dirty: boolean
  /** a request is running: buttons wait */
  busy: boolean
  permissions: DocumentPermissions
  onSave: () => Promise<boolean>
  /**
   * Before the confirmation: save if needed, then give what the dialog shows: the totals (the SERVER's, after the
   * save; leave out for documents without amounts). null = stop (the save failed: its errors are already shown).
   */
  prepareValidate: () => Promise<{ totals?: TotalsView } | null>
  /** validates; returns the legal number, or null if refused (errors already shown) */
  onValidate: () => Promise<string | null>
  /** cancels with the reason; false if refused */
  onCancel: (reason: string) => Promise<boolean>
  onDelete: () => Promise<boolean>
  currency: string
  showStamp?: boolean
  /** more buttons (Réceptionner, Créer un avoir...) */
  extra?: ReactNode
}

/**
 * The buttons of a document, by status and permission:
 *  - new / DRAFT: Enregistrer le brouillon (edit), Valider (validate: saves first if needed, then a dialog with
 *    the totals; after success "Document validé : N°"), Supprimer le brouillon (edit, saved drafts only);
 *  - VALIDATED: Annuler (cancel permission + cancellable type), with a required reason;
 *  - CANCELLED: nothing.
 */
export function DocumentActionBar(props: DocumentActionBarProps) {
  const { t } = useTranslation()
  const { modal } = App.useApp()
  const [confirm, setConfirm] = useState<{ totals?: TotalsView } | null>(null)
  const [validating, setValidating] = useState(false)
  const [cancelOpen, setCancelOpen] = useState(false)
  const [cancelForm] = Form.useForm<{ reason: string }>()
  const draft = props.status === null || props.status === 'DRAFT'

  async function startValidate() {
    const prepared = await props.prepareValidate()
    if (prepared !== null) setConfirm(prepared)
  }

  async function confirmValidate() {
    setValidating(true)
    try {
      const number = await props.onValidate()
      setConfirm(null)
      if (number !== null) {
        modal.success({ title: t('documents.actions.validatedTitle'), content: t('documents.actions.validatedText', { number }) })
      }
    } finally {
      setValidating(false)
    }
  }

  function askDelete() {
    modal.confirm({
      title: t('documents.actions.deleteTitle'),
      content: t('documents.actions.deleteText'),
      okText: t('documents.actions.delete'),
      cancelText: t('common.cancel'),
      okButtonProps: { danger: true },
      onOk: () => props.onDelete(),
    })
  }

  return (
    <Flex wrap gap={8} align="center">
      {draft && props.permissions.edit && (
        <Button onClick={() => void props.onSave()} loading={props.busy} disabled={!props.dirty && props.status !== null}>
          {t('documents.actions.saveDraft')}
        </Button>
      )}
      {draft && props.permissions.validate && (
        <Button type="primary" onClick={() => void startValidate()} loading={props.busy}>
          {t('documents.actions.validate')}
        </Button>
      )}
      {props.status === 'DRAFT' && props.permissions.edit && (
        <Button danger onClick={askDelete} disabled={props.busy}>
          {t('documents.actions.deleteDraft')}
        </Button>
      )}
      {props.status === 'VALIDATED' && props.permissions.cancel && (
        <Button danger onClick={() => setCancelOpen(true)} disabled={props.busy}>
          {t('documents.actions.cancel')}
        </Button>
      )}
      {props.extra}

      <Modal
        open={confirm !== null}
        title={t('documents.actions.validateTitle')}
        okText={t('documents.actions.validate')}
        cancelText={t('common.cancel')}
        confirmLoading={validating}
        onOk={() => void confirmValidate()}
        onCancel={() => setConfirm(null)}
        destroyOnHidden
      >
        <Typography.Paragraph>{t('documents.actions.validateText')}</Typography.Paragraph>
        {confirm?.totals !== undefined && (
          <TotalsPanel totals={confirm.totals} currency={props.currency} showStamp={props.showStamp} />
        )}
      </Modal>

      <Modal
        open={cancelOpen}
        title={t('documents.actions.cancelTitle')}
        okText={t('documents.actions.cancelConfirm')}
        okButtonProps={{ danger: true }}
        cancelText={t('common.close')}
        confirmLoading={props.busy}
        onCancel={() => setCancelOpen(false)}
        onOk={() => cancelForm.submit()}
        destroyOnHidden
      >
        <Form
          form={cancelForm}
          layout="vertical"
          onFinish={async ({ reason }) => {
            if (await props.onCancel(reason)) setCancelOpen(false)
          }}
        >
          <Form.Item
            name="reason"
            label={t('documents.actions.cancelReason')}
            rules={[required(t), maxLength(t, LIMITS.TEXT)]}
          >
            <Input.TextArea autoSize={{ minRows: 2, maxRows: 5 }} />
          </Form.Item>
        </Form>
      </Modal>
    </Flex>
  )
}
