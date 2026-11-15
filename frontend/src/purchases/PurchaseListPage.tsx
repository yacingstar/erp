import { Segmented, Tag, type TableColumnsType } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Navigate, useNavigate, useParams } from 'react-router'
import { useSession } from '../auth/session'
import { DocumentListPage } from '../documents/DocumentListPage'
import { DocumentStatusTag } from '../documents/DocumentStatusTag'
import { SupplierSelect } from '../documents/fields'
import { formatDate } from '../format/date'
import { formatMoney } from '../format/number'
import { KIND_OF_TYPE, PURCHASE_LIST_KEY, purchasePath, purchasesApi, TYPE_OF_KIND } from './api'
import { PaidStatusTag } from '../payments/InstrumentStatusTag'
import { ReceptionStatusTag } from './ReceptionStatusTag'
import type { PurchaseDocType, PurchaseListItem } from './types'

const TYPES: PurchaseDocType[] = ['ORDER', 'RECEIPT', 'INVOICE', 'CREDIT_NOTE']

/**
 * Achats > Commandes / Réceptions / Factures fournisseurs / Avoirs fournisseurs: ONE list page, the type comes from
 * the URL (/app/purchases/orders...) and the type switch changes the URL. Filters: status, supplier, dates, q
 * (our number or the supplier's invoice number). "Nouveau" with purchases.create (credit notes: purchases.credit_note).
 */
export default function PurchaseListPage() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { kind } = useParams()
  const { hasPermission } = useSession()
  const [supplierId, setSupplierId] = useState<number | undefined>(undefined)
  const docType = TYPE_OF_KIND[kind ?? '']
  if (docType === undefined) return <Navigate to="/app/purchases/orders" replace />

  const canCreate = hasPermission(docType === 'CREDIT_NOTE' ? 'purchases.credit_note' : 'purchases.create')

  const columns: TableColumnsType<PurchaseListItem> = [
    { key: 'number', title: t('documents.fields.number'), dataIndex: 'number', sorter: true, render: (n?: string) => n ?? t('documents.noNumber') },
    { key: 'docDate', title: t('documents.fields.docDate'), dataIndex: 'docDate', sorter: true, render: formatDate },
    { key: 'supplier', title: t('documents.fields.supplier'), dataIndex: 'supplierName' },
    ...(docType === 'INVOICE' || docType === 'CREDIT_NOTE'
      ? [{ key: 'supplierInvoiceNumber', title: t('purchases.fields.supplierInvoiceNumber'), dataIndex: 'supplierInvoiceNumber' }]
      : []),
    {
      key: 'status',
      title: t('common.status'),
      render: (_v: unknown, row: PurchaseListItem) => (
        <>
          <DocumentStatusTag status={row.status} />
          {row.receptionStatus !== undefined && <ReceptionStatusTag status={row.receptionStatus} />}
          {docType === 'INVOICE' && row.status !== 'CANCELLED' && (
            <Tag>{t(row.movesStock ? 'purchases.invoiceMode.direct' : 'purchases.invoiceMode.fromReceipts')}</Tag>
          )}
          {docType === 'INVOICE' && <PaidStatusTag status={row.paymentStatus} />}
          {docType === 'CREDIT_NOTE' && (
            <Tag>{t(row.movesStock ? 'purchases.creditKind.returnsGoods' : 'purchases.creditKind.financial')}</Tag>
          )}
        </>
      ),
    },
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
            render: (value?: number) => (value === undefined ? '' : formatMoney(value)),
          },
        ]
      : []),
  ]

  return (
    <DocumentListPage<PurchaseListItem>
      key={docType}
      title={t(`purchases.titles.${docType}`)}
      queryKey={PURCHASE_LIST_KEY}
      fetchList={purchasesApi.list}
      columns={columns}
      filters={{ docType, supplierId }}
      searchPlaceholder={t('purchases.searchPlaceholder')}
      filtersNode={
        <div style={{ width: 260 }} aria-label={t('documents.fields.supplier')}>
          <SupplierSelect value={supplierId} onChange={setSupplierId} allowClear placeholder={t('purchases.allSuppliers')} />
        </div>
      }
      toolbarExtra={
        <Segmented<PurchaseDocType>
          aria-label={t('purchases.typeFilter')}
          value={docType}
          onChange={(type) => void navigate(`/app/purchases/${KIND_OF_TYPE[type]}`)}
          options={TYPES.map((type) => ({ value: type, label: t(`purchases.short.${type}`) }))}
        />
      }
      onNew={canCreate ? () => void navigate(purchasePath(docType, 'new')) : undefined}
      newLabel={t(`purchases.new.${docType}`)}
      onOpen={(row) => void navigate(purchasePath(row.docType, row.id))}
    />
  )
}

