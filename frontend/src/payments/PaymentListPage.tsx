import { Button, Select, Tag, type TableColumnsType } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Navigate, useNavigate, useParams } from 'react-router'
import { useSession } from '../auth/session'
import { DocumentListPage } from '../documents/DocumentListPage'
import { DocumentStatusTag } from '../documents/DocumentStatusTag'
import { CustomerSelect, SupplierSelect } from '../documents/fields'
import { formatDate } from '../format/date'
import { formatMoney } from '../format/number'
import { DIRECTION_OF_KIND, PAYMENT_LIST_KEY, paymentPath, paymentsApi, refundPath, useActiveAccounts, writePermission } from './api'
import { InstrumentStatusTag } from './InstrumentStatusTag'
import { PAYMENT_METHOD_CODES, type PaymentListItem, type PaymentMethodCode } from './types'
import { codeAndName, systemName } from '../i18n/systemLabels'

/**
 * Paiements > Encaissements (IN, from customers) / Décaissements (OUT, to suppliers): the shared DocumentListPage
 * (search = our number or the cheque number, status, dates) + partner, method and account filters. "Nouveau" with
 * payments.receive / payments.pay.
 */
export default function PaymentListPage() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { kind } = useParams()
  const { me, hasPermission } = useSession()
  const [partnerId, setPartnerId] = useState<number | undefined>(undefined)
  const [method, setMethod] = useState<PaymentMethodCode | undefined>(undefined)
  const [accountId, setAccountId] = useState<number | undefined>(undefined)
  const accounts = useActiveAccounts(hasPermission('treasury.view'))
  const direction = DIRECTION_OF_KIND[kind ?? '']
  if (direction === undefined) return <Navigate to="/app/payments/receipts" replace />
  const currency = me.currentCompany?.currency ?? 'DZD'
  const isIn = direction === 'IN'

  const columns: TableColumnsType<PaymentListItem> = [
    { key: 'number', title: t('documents.fields.number'), dataIndex: 'number', sorter: true, render: (n?: string) => n ?? t('documents.noNumber') },
    { key: 'paymentDate', title: t('payments.fields.date'), dataIndex: 'paymentDate', sorter: true, render: formatDate },
    { key: 'partner', title: t(isIn ? 'documents.fields.customer' : 'documents.fields.supplier'), dataIndex: 'partnerName', render: (name: string) => systemName('customer', name) },
    {
      key: 'method',
      title: t('payments.fields.method'),
      render: (_v, row) => (
        <>
          {t(`payments.methods.${row.method}`)}
          {row.instrumentNumber != null && ` ${row.instrumentNumber}`}{' '}
          {row.instrumentStatus != null && row.status === 'VALIDATED' && <InstrumentStatusTag status={row.instrumentStatus} />}
        </>
      ),
    },
    { key: 'status', title: t('common.status'), render: (_v, row) => <DocumentStatusTag status={row.status} /> },
    { key: 'amount', title: t('payments.fields.amount'), dataIndex: 'amount', sorter: true, align: 'end', render: (v: number) => formatMoney(v, currency) },
    {
      key: 'unallocated',
      title: t('payments.allocations.advance'),
      align: 'end',
      render: (_v, row) =>
        row.status === 'VALIDATED' && row.unallocated > 0 ? <Tag color="orange">{formatMoney(row.unallocated, currency)}</Tag> : '',
    },
  ]

  return (
    <DocumentListPage<PaymentListItem>
      key={direction}
      title={t(isIn ? 'payments.titles.IN' : 'payments.titles.OUT')}
      queryKey={PAYMENT_LIST_KEY}
      fetchList={paymentsApi.list}
      columns={columns}
      filters={{
        direction,
        customerId: isIn ? partnerId : undefined,
        supplierId: isIn ? undefined : partnerId,
        method,
        treasuryAccountId: accountId,
      }}
      searchPlaceholder={t('payments.searchPlaceholder')}
      filtersNode={
        <>
          <div style={{ width: 240 }}>
            {isIn ? (
              <CustomerSelect aria-label={t('documents.fields.customer')} value={partnerId} onChange={setPartnerId} allowClear placeholder={t('sales.allCustomers')} />
            ) : (
              <SupplierSelect value={partnerId} onChange={setPartnerId} allowClear placeholder={t('payments.allSuppliers')} />
            )}
          </div>
          <Select<PaymentMethodCode>
            allowClear
            style={{ width: 160 }}
            aria-label={t('payments.fields.method')}
            placeholder={t('payments.allMethods')}
            value={method}
            onChange={setMethod}
            options={PAYMENT_METHOD_CODES.map((m) => ({ value: m, label: t(`payments.methods.${m}`) }))}
          />
          {hasPermission('treasury.view') && (
            <Select<number>
              allowClear
              style={{ width: 200 }}
              aria-label={t('payments.fields.account')}
              placeholder={t('payments.allAccounts')}
              value={accountId}
              onChange={setAccountId}
              options={(accounts.data ?? []).map((a) => ({ value: a.id, label: codeAndName('account', a) }))}
            />
          )}
        </>
      }
      toolbarExtra={
        hasPermission(writePermission(direction)) ? (
          // OUT to a customer (on « Décaissements ») / IN from a supplier (on « Encaissements »): refunds, prompt 24
          <Button onClick={() => void navigate(refundPath(isIn ? 'SUPPLIER' : 'CUSTOMER'))}>
            {t(isIn ? 'payments.refunds.new.SUPPLIER' : 'payments.refunds.new.CUSTOMER')}
          </Button>
        ) : undefined
      }
      onNew={hasPermission(writePermission(direction)) ? () => void navigate(paymentPath(direction, 'new')) : undefined}
      newLabel={t(isIn ? 'payments.new.IN' : 'payments.new.OUT')}
      onOpen={(row) => void navigate(paymentPath(row.direction, row.id))}
    />
  )
}
