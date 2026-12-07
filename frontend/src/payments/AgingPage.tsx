/**
 * Paiements > Créances clients / Dettes fournisseurs (reports.finance): the aging table at a date (default today):
 * per partner what remains due, by days past the due date (not due, 0-30, 31-60, 61-90, over 90), the credits
 * (advances, over-payments) and the balance; totals at the bottom. A click on a partner opens its statement.
 */
import { useQuery } from '@tanstack/react-query'
import { Alert, DatePicker, Flex, Table, Typography, type TableColumnsType } from 'antd'
import dayjs from 'dayjs'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useNavigate } from 'react-router'
import { useSession } from '../auth/session'
import { formatMoney } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import { PAYMENTS_KEY, statementPath, statementsApi } from './api'
import { AGING_BUCKETS } from './paymentLogic'
import type { AgingRow, PartnerType } from './types'
import { systemName } from '../i18n/systemLabels'


function AgingPage({ partnerType }: { partnerType: PartnerType }) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { me } = useSession()
  const currency = me.currentCompany?.currency ?? 'DZD'
  const [asOf, setAsOf] = useState<string | null>(null)
  const aging = useQuery({
    queryKey: [...PAYMENTS_KEY, 'aging', partnerType, asOf],
    queryFn: ({ signal }) => statementsApi.aging(partnerType, asOf, signal),
  })
  const money = (v: number) => formatMoney(v, currency)
  const isCustomer = partnerType === 'CUSTOMER'

  const columns: TableColumnsType<AgingRow> = [
    { key: 'partner', title: t(isCustomer ? 'documents.fields.customer' : 'documents.fields.supplier'), render: (_v, r) => `${r.partnerCode ?? ''} — ${systemName('customer', r.partnerName ?? '', r.partnerCode)}` },
    ...AGING_BUCKETS.map((bucket) => ({
      key: bucket,
      title: t(`payments.aging.${bucket}`),
      align: 'end' as const,
      render: (_v: unknown, r: AgingRow) => (r[bucket] === 0 ? '' : money(r[bucket])),
    })),
    { key: 'totalDue', title: t('payments.aging.totalDue'), align: 'end', render: (_v, r) => money(r.totalDue) },
    { key: 'credits', title: t('payments.aging.credits'), align: 'end', render: (_v, r) => (r.credits === 0 ? '' : money(r.credits)) },
    { key: 'balance', title: t('payments.aging.balance'), align: 'end', render: (_v, r) => <strong>{money(r.balance)}</strong> },
  ]
  const totals = aging.data?.totals

  return (
    <Flex vertical gap={16}>
      <Flex wrap gap={12} align="center" justify="space-between">
        <Typography.Title level={3} style={{ margin: 0 }}>
          {t(isCustomer ? 'payments.aging.titleCustomers' : 'payments.aging.titleSuppliers')}
        </Typography.Title>
        <Flex gap={8} align="center">
          <Typography.Text>{t('payments.aging.asOf')}</Typography.Text>
          <DatePicker
            aria-label={t('payments.aging.asOf')}
            format="DD/MM/YYYY"
            value={asOf === null ? dayjs() : dayjs(asOf)}
            onChange={(d) => setAsOf(d === null ? null : d.format('YYYY-MM-DD'))}
          />
        </Flex>
      </Flex>
      {aging.error && <Alert type="error" showIcon title={errorMessage(t, aging.error)} />}
      <Table<AgingRow>
        rowKey={(r) => String(r.partnerId)}
        size="middle"
        loading={aging.isFetching}
        dataSource={aging.data?.rows ?? []}
        columns={columns}
        pagination={false}
        scroll={{ x: 'max-content' }}
        locale={{ emptyText: t('payments.aging.empty') }}
        onRow={(r) => ({
          onClick: () => r.partnerId !== undefined && void navigate(statementPath(partnerType, r.partnerId)),
          style: { cursor: 'pointer' },
        })}
        summary={() =>
          totals === undefined ? null : (
            <Table.Summary.Row>
              <Table.Summary.Cell index={0}>
                <strong>{t('payments.statement.totals')}</strong>
              </Table.Summary.Cell>
              {AGING_BUCKETS.map((bucket, i) => (
                <Table.Summary.Cell key={bucket} index={i + 1} align="end">
                  <span data-total={bucket}>{money(totals[bucket])}</span>
                </Table.Summary.Cell>
              ))}
              <Table.Summary.Cell index={6} align="end">
                {money(totals.totalDue)}
              </Table.Summary.Cell>
              <Table.Summary.Cell index={7} align="end">
                {money(totals.credits)}
              </Table.Summary.Cell>
              <Table.Summary.Cell index={8} align="end">
                <strong data-total="balance">{money(totals.balance)}</strong>
              </Table.Summary.Cell>
            </Table.Summary.Row>
          )
        }
      />
    </Flex>
  )
}

export function ReceivablesPage() {
  return <AgingPage partnerType="CUSTOMER" />
}

export function PayablesPage() {
  return <AgingPage partnerType="SUPPLIER" />
}
