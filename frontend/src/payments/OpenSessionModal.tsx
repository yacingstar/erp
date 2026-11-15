import { useQueryClient } from '@tanstack/react-query'
import { Alert, App, Flex, Input, Modal, Typography } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { DecimalInput } from '../components/DecimalInput'
import { formatMoney } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import { TREASURY_KEY, treasuryApi } from './api'
import { openingGap } from './cashLogic'
import type { CashAccount, CashSession } from './types'

/**
 * « Ouvrir la caisse »: the opening amount is proposed = the box balance (the cash that should be in it). Typing
 * another amount shows the gap that will be written as « Écart de caisse (ouverture) ».
 */
export function OpenSessionModal(props: { box: CashAccount | null; currency: string; onClose: () => void; onOpened?: (s: CashSession) => void }) {
  const { t } = useTranslation()
  const { message } = App.useApp()
  const queryClient = useQueryClient()
  const balance = props.box?.balance ?? 0
  const [amount, setAmount] = useState<number | null>(Math.max(0, balance))
  const [notes, setNotes] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const gap = openingGap(balance, amount)
  const money = (v: number) => formatMoney(v, props.currency)

  async function open() {
    if (props.box === null || amount === null || Number.isNaN(amount) || amount < 0) return
    setBusy(true)
    setError(null)
    try {
      // the proposed amount unchanged = null: the server takes the balance, no adjustment
      const session = await treasuryApi.openSession(props.box.id, gap === 0 ? null : amount, notes.trim() === '' ? null : notes.trim())
      void queryClient.invalidateQueries({ queryKey: TREASURY_KEY })
      void message.success(t('payments.cash.opened', { box: props.box.code }))
      props.onOpened?.(session)
      props.onClose()
    } catch (e) {
      setError(errorMessage(t, e))
    } finally {
      setBusy(false)
    }
  }

  return (
    <Modal
      open={props.box !== null}
      title={t('payments.cash.openTitle', { box: props.box?.code ?? '' })}
      okText={t('payments.cash.open')}
      cancelText={t('common.cancel')}
      okButtonProps={{ disabled: amount === null || Number.isNaN(amount) || amount < 0 }}
      confirmLoading={busy}
      onOk={() => void open()}
      onCancel={props.onClose}
      destroyOnHidden
    >
      <Flex vertical gap={12}>
        {error !== null && <Alert type="error" showIcon title={error} />}
        <Typography.Text>{t('payments.cash.proposed', { amount: money(Math.max(0, balance)) })}</Typography.Text>
        <label htmlFor="opening-amount">{t('payments.cash.openingAmount')}</label>
        <DecimalInput id="opening-amount" aria-label={t('payments.cash.openingAmount')} value={amount} onChange={setAmount} autoFocus />
        {gap !== null && gap !== 0 && (
          <Alert type="warning" showIcon data-testid="opening-gap" title={t('payments.cash.openingGap', { amount: money(gap) })} />
        )}
        <Input.TextArea aria-label={t('fields.notes')} placeholder={t('fields.notes')} value={notes} onChange={(e) => setNotes(e.target.value)} autoSize={{ minRows: 1, maxRows: 3 }} />
      </Flex>
    </Modal>
  )
}
