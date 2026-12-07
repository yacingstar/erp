import { Segmented, Tag, type TableColumnsType } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Navigate, useNavigate, useParams } from 'react-router'
import { useSession } from '../auth/session'
import { DocumentListPage } from '../documents/DocumentListPage'
import { DocumentStatusTag } from '../documents/DocumentStatusTag'
import { CustomerSelect, DepotSelect } from '../documents/fields'
import { formatDate } from '../format/date'
import { formatMoney } from '../format/number'
import { PaidStatusTag } from '../payments/InstrumentStatusTag'
import { KIND_OF_TYPE, SALES_LIST_KEY, salesApi, salesPath, TYPE_OF_KIND } from './api'
import type { SalesDocType, SalesListItem } from './types'
import { systemName } from '../i18n/systemLabels'

const TYPES: SalesDocType[] = ['PROFORMA', 'DELIVERY', 'INVOICE', 'CREDIT_NOTE']
type CounterChoice = 'all' | 'counter' | 'notCounter'

/**
 * Ventes > Proformas / Bons de livraison / Factures / Avoirs: ONE list page (the shared DocumentListPage), the type
 * comes from the URL and the type switch changes the URL. Filters: status, customer, depot, dates, q (our number or
 * the customer's name); invoices also "vente comptoir" yes / no. "Nouveau" with sales.create (avoirs:
 * sales.credit_note).
 */
export default function SalesListPage() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { kind } = useParams()
  const { hasPermission } = useSession()
  const [customerId, setCustomerId] = useState<number | undefined>(undefined)
  const [depotId, setDepotId] = useState<number | undefined>(undefined)
  const [counter, setCounter] = useState<CounterChoice>('all')
  const docType = TYPE_OF_KIND[kind ?? '']
  if (docType === undefined) return <Navigate to="/app/sales/invoices" replace />

  const canCreate = hasPermission(docType === 'CREDIT_NOTE' ? 'sales.credit_note' : 'sales.create')

  const columns: TableColumnsType<SalesListItem> = [
    { key: 'number', title: t('documents.fields.number'), dataIndex: 'number', sorter: true, render: (n?: string) => n ?? t('documents.noNumber') },
    { key: 'docDate', title: t('documents.fields.docDate'), dataIndex: 'docDate', sorter: true, render: formatDate },
    { key: 'customerName', title: t('documents.fields.customer'), dataIndex: 'customerName', sorter: true, render: (name: string) => systemName('customer', name) },
    {
      key: 'status',
      title: t('common.status'),
      render: (_v: unknown, row: SalesListItem) => (
        <>
          <DocumentStatusTag status={row.status} />
          {row.counterSale && <Tag color="blue">{t('sales.counterSale')}</Tag>}
          {docType === 'INVOICE' && !row.counterSale && row.status !== 'CANCELLED' && (
            <Tag>{t(row.movesStock ? 'sales.invoiceMode.direct' : 'sales.invoiceMode.fromDeliveries')}</Tag>
          )}
          {docType === 'INVOICE' && <PaidStatusTag status={row.paymentStatus} />}
          {docType === 'CREDIT_NOTE' && <Tag>{t(row.movesStock ? 'sales.creditKind.returnsGoods' : 'sales.creditKind.financial')}</Tag>}
        </>
      ),
    },
    ...(docType === 'INVOICE'
      ? [
          {
            key: 'paymentMethod',
            title: t('sales.fields.paymentMethod'),
            dataIndex: 'paymentMethod',
            render: (m?: string) => (m == null ? '' : t(`sales.paymentMethods.${m}`)),
          },
        ]
      : []),
    {
      key: 'totalTtc',
      title: t('documents.totals.totalTtc'),
      dataIndex: 'totalTtc',
      sorter: true,
      align: 'end',
      render: (value: number) => formatMoney(value),
    },
    ...(docType === 'INVOICE'
      ? [
          {
            key: 'remainingTtc',
            title: t('payments.remaining'),
            dataIndex: 'remainingTtc',
            align: 'end' as const,
            render: (value?: number) => (value == null ? '' : formatMoney(value)),
          },
        ]
      : []),
  ]

  return (
    <DocumentListPage<SalesListItem>
      key={docType}
      title={t(`sales.titles.${docType}`)}
      queryKey={SALES_LIST_KEY}
      fetchList={salesApi.list}
      columns={columns}
      filters={{
        docType,
        customerId,
        depotId,
        counterSale: docType === 'INVOICE' && counter !== 'all' ? String(counter === 'counter') : undefined,
      }}
      searchPlaceholder={t('sales.searchPlaceholder')}
      filtersNode={
        <>
          <div style={{ width: 240 }}>
            <CustomerSelect
              aria-label={t('documents.fields.customer')}
              value={customerId}
              onChange={setCustomerId}
              allowClear
              placeholder={t('sales.allCustomers')}
            />
          </div>
          {/* a depot filter is useful only with several depots */}
          <div style={{ width: 200 }}>
            <DepotSelect
              aria-label={t('documents.fields.depot')}
              value={depotId}
              onChange={setDepotId}
              allowClear
              placeholder={t('sales.allDepots')}
            />
          </div>
          {docType === 'INVOICE' && (
            <Segmented<CounterChoice>
              aria-label={t('sales.counterFilter')}
              value={counter}
              onChange={setCounter}
              options={[
                { value: 'all', label: t('sales.counterChoice.all') },
                { value: 'counter', label: t('sales.counterChoice.counter') },
                { value: 'notCounter', label: t('sales.counterChoice.notCounter') },
              ]}
            />
          )}
        </>
      }
      toolbarExtra={
        <Segmented<SalesDocType>
          aria-label={t('sales.typeFilter')}
          value={docType}
          onChange={(type) => void navigate(`/app/sales/${KIND_OF_TYPE[type]}`)}
          options={TYPES.map((type) => ({ value: type, label: t(`sales.short.${type}`) }))}
        />
      }
      onNew={canCreate ? () => void navigate(salesPath(docType, 'new')) : undefined}
      newLabel={t(`sales.new.${docType}`)}
      onOpen={(row) => void navigate(salesPath(row.docType, row.id))}
    />
  )
}
