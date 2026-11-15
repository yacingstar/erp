import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, App, Button, DatePicker, Descriptions, Flex, Skeleton, Typography } from 'antd'
import dayjs from 'dayjs'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSession } from '../auth/session'
import { DecimalInput } from '../components/DecimalInput'
import { formatMoney } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import { openingBalancesApi, PAYMENTS_KEY } from './api'
import type { OpeningBalance, PartnerType } from './types'

/**
 * "Solde initial" tab of the customer / supplier form: the starting debt (date + amount; positive = the customer
 * owes us / we owe the supplier). Read with payments.view or treasury.view; written with treasury.edit. Never below
 * what payments already allocated to it, not deleted once allocated (the server says so).
 */
export function OpeningBalanceTab({ partnerType, partnerId }: { partnerType: PartnerType; partnerId: number }) {
  const { t } = useTranslation()
  const { message } = App.useApp()
  const queryClient = useQueryClient()
  const { me, hasPermission } = useSession()
  const currency = me.currentCompany?.currency ?? 'DZD'
  const canEdit = hasPermission('treasury.edit')
  const key = [...PAYMENTS_KEY, 'opening-balance', partnerType, partnerId]
  const query = useQuery({
    queryKey: key,
    queryFn: async ({ signal }) => (await openingBalancesApi.of(partnerType, partnerId, signal)).items[0] ?? null,
  })
  if (query.isPending) return <Skeleton active />
  if (query.error) return <Alert type="warning" showIcon title={errorMessage(t, query.error)} />
  return (
    <OpeningBalanceForm
      key={query.data?.id ?? 'none'}
      current={query.data}
      canEdit={canEdit}
      currency={currency}
      onSave={async (date, amount) => {
        try {
          if (query.data === null) {
            await openingBalancesApi.create({
              ...(partnerType === 'CUSTOMER' ? { customerId: partnerId } : { supplierId: partnerId }),
              balanceDate: date,
              amount,
            })
          } else {
            await openingBalancesApi.update(query.data.id, { balanceDate: date, amount, notes: query.data.notes ?? null })
          }
          void message.success(t('drawer.saved'))
          await queryClient.invalidateQueries({ queryKey: PAYMENTS_KEY })
          void queryClient.invalidateQueries({ queryKey: ['sales'] })
          return null
        } catch (error) {
          return errorMessage(t, error)
        }
      }}
      onDelete={async () => {
        try {
          await openingBalancesApi.remove((query.data as OpeningBalance).id)
          void message.success(t('payments.opening.deleted'))
          await queryClient.invalidateQueries({ queryKey: PAYMENTS_KEY })
          return null
        } catch (error) {
          return errorMessage(t, error)
        }
      }}
    />
  )
}

function OpeningBalanceForm(props: {
  current: OpeningBalance | null
  canEdit: boolean
  currency: string
  onSave: (date: string | null, amount: number) => Promise<string | null>
  onDelete: () => Promise<string | null>
}) {
  const { t } = useTranslation()
  const [date, setDate] = useState<string | null>(props.current?.balanceDate ?? dayjs().format('YYYY-MM-DD'))
  const [amount, setAmount] = useState<number | null>(props.current?.amount ?? null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const money = (v: number) => formatMoney(v, props.currency)
  const valid = amount !== null && !Number.isNaN(amount) && amount !== 0

  async function run(work: () => Promise<string | null>) {
    setBusy(true)
    setError(await work())
    setBusy(false)
  }

  return (
    <Flex vertical gap={12} data-testid="opening-balance-tab">
      <Typography.Paragraph type="secondary">{t('payments.opening.help')}</Typography.Paragraph>
      {error !== null && <Alert type="error" showIcon title={error} />}
      <label htmlFor="opening-date">{t('payments.opening.date')}</label>
      <DatePicker
        id="opening-date"
        format="DD/MM/YYYY"
        disabled={!props.canEdit}
        value={date === null ? null : dayjs(date)}
        onChange={(d) => setDate(d === null ? null : d.format('YYYY-MM-DD'))}
      />
      <label htmlFor="opening-amount-partner">{t('payments.opening.amount')}</label>
      <DecimalInput id="opening-amount-partner" aria-label={t('payments.opening.amount')} disabled={!props.canEdit} value={amount} onChange={setAmount} />
      {props.current !== null && (
        <Descriptions size="small" column={1}>
          <Descriptions.Item label={t('payments.opening.allocated')}>{money(props.current.allocated)}</Descriptions.Item>
          <Descriptions.Item label={t('payments.opening.remaining')}>{money(props.current.remaining)}</Descriptions.Item>
        </Descriptions>
      )}
      {props.canEdit && (
        <Flex gap={8}>
          <Button type="primary" loading={busy} disabled={!valid} onClick={() => void run(() => props.onSave(date, amount as number))}>
            {t('common.save')}
          </Button>
          {props.current !== null && (
            <Button danger disabled={busy || props.current.allocated > 0} onClick={() => void run(props.onDelete)}>
              {t('payments.opening.delete')}
            </Button>
          )}
        </Flex>
      )}
    </Flex>
  )
}
