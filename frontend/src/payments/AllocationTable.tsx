import { Alert, Button, Empty, Flex, Table, Tag, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { DecimalInput } from '../components/DecimalInput'
import { formatDate } from '../format/date'
import { formatMoney } from '../format/number'
import { autoAllocate, itemKey, summarize, type AllocationValues } from './allocation'
import type { OpenItem } from './types'

export interface AllocationTableProps {
  items: readonly OpenItem[]
  /** the payment amount (or, on a validated payment, its free advance) */
  amount: number | null
  value: AllocationValues
  onChange: (value: AllocationValues) => void
  currency: string
  disabled?: boolean
  loading?: boolean
  /** "Avance (non affectée)" or "Reste à affecter" */
  restLabel?: string
}

/**
 * The open invoices (and the opening balance) of the partner with what remains to pay, one amount per row,
 * "Répartir automatiquement" (oldest due first), and below: allocated / advance. A row above its remaining or a total
 * above the payment is red (the server would refuse it: ALLOCATION_EXCEEDS_REMAINING / _PAYMENT).
 */
export function AllocationTable(props: AllocationTableProps) {
  const { t } = useTranslation()
  const summary = summarize(props.items, props.amount, props.value)
  const money = (value: number) => formatMoney(value, props.currency)
  const label = (item: OpenItem) =>
    item.type === 'OPENING_BALANCE'
      ? t('payments.allocations.openingBalance')
      : item.type === 'ADVANCE'
        ? t('payments.refunds.advanceOf', { number: item.number ?? '' })
        : `${item.number ?? ''}${item.supplierInvoiceNumber ? ` (${item.supplierInvoiceNumber})` : ''}`

  return (
    <Flex vertical gap={8} data-testid="allocation-table">
      <Flex wrap gap={8} align="center" justify="space-between">
        <Typography.Text strong>{t('payments.allocations.title')}</Typography.Text>
        {!props.disabled && (
          <Flex gap={8}>
            <Button
              onClick={() => props.onChange(autoAllocate(props.items, props.amount))}
              disabled={props.items.length === 0 || props.amount === null || Number.isNaN(props.amount)}
            >
              {t('payments.allocations.auto')}
            </Button>
            <Button onClick={() => props.onChange({})} disabled={summary.allocated === 0}>
              {t('payments.allocations.clear')}
            </Button>
          </Flex>
        )}
      </Flex>
      <Table<OpenItem>
        rowKey={itemKey}
        size="small"
        pagination={false}
        loading={props.loading}
        dataSource={[...props.items]}
        scroll={{ x: 'max-content' }}
        locale={{ emptyText: <Empty description={t('payments.allocations.nothingOpen')} /> }}
        rowClassName={(item) => (summary.rowErrors.includes(itemKey(item)) ? 'line-error' : '')}
        columns={[
          {
            key: 'doc',
            title: t('payments.allocations.document'),
            render: (_v, item) => (
              <>
                {label(item)} {item.type === 'OPENING_BALANCE' && <Tag>{t('payments.allocations.openingTag')}</Tag>}
                {item.type === 'CREDIT_NOTE' && <Tag color="blue">{t('payments.refunds.creditNoteTag')}</Tag>}
              </>
            ),
          },
          { key: 'docDate', title: t('documents.fields.docDate'), render: (_v, item) => formatDate(item.docDate) },
          { key: 'dueDate', title: t('documents.fields.dueDate'), render: (_v, item) => formatDate(item.dueDate) },
          { key: 'total', title: t('payments.allocations.total'), align: 'end', render: (_v, item) => money(item.total) },
          {
            key: 'remaining',
            title: t('payments.allocations.remaining'),
            align: 'end',
            render: (_v, item) => <span data-remaining={itemKey(item)}>{money(item.remaining)}</span>,
          },
          {
            key: 'amount',
            title: t('payments.allocations.amount'),
            width: 160,
            render: (_v, item, index) => (
              <DecimalInput
                aria-label={t('payments.allocations.amountOf', { line: index + 1 })}
                value={props.value[itemKey(item)] ?? null}
                disabled={props.disabled}
                status={summary.rowErrors.includes(itemKey(item)) ? 'error' : undefined}
                onChange={(value) => props.onChange({ ...props.value, [itemKey(item)]: value })}
              />
            ),
          },
        ]}
      />
      <Flex wrap gap={24} justify="end">
        <Typography.Text>
          {t('payments.allocations.allocated')}{t('common.colon')}<strong data-testid="allocated">{money(summary.allocated)}</strong>
        </Typography.Text>
        <Typography.Text type={summary.unallocated > 0 ? 'warning' : undefined}>
          {props.restLabel ?? t('payments.allocations.advance')} :{' '}
          <strong data-testid="unallocated">{money(Math.max(0, summary.unallocated))}</strong>
        </Typography.Text>
      </Flex>
      {summary.exceedsPayment && <Alert type="error" showIcon title={t('payments.allocations.exceedsPayment')} />}
      {summary.rowErrors.length > 0 && <Alert type="error" showIcon title={t('payments.allocations.exceedsRemaining')} />}
      {!summary.exceedsPayment && summary.unallocated > 0 && (
        <Alert type="info" showIcon title={t('payments.allocations.advanceHint', { amount: money(summary.unallocated) })} />
      )}
    </Flex>
  )
}
