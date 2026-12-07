/**
 * Stock > Transferts and Stock > Inventaires: the document lists (documents/DocumentListPage), one route each.
 */
import { Segmented, Select, Tag, type TableColumnsType } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useNavigate } from 'react-router'
import { useSession } from '../auth/session'
import { DocumentListPage } from '../documents/DocumentListPage'
import { DocumentStatusTag } from '../documents/DocumentStatusTag'
import { formatDate } from '../format/date'
import { COUNT_LIST_KEY, stockApi, TRANSFER_LIST_KEY } from './api'
import type { CountKind, CountListItem, TransferListItem } from './types'
import { codeAndName } from '../i18n/systemLabels'

function DepotFilter(props: { value?: number; onChange: (value?: number) => void }) {
  const { t } = useTranslation()
  const { me } = useSession()
  return (
    <Select
      allowClear
      style={{ width: 220 }}
      aria-label={t('documents.fields.depot')}
      placeholder={t('stock.allDepots')}
      value={props.value}
      onChange={props.onChange}
      options={me.depots.map((d) => ({ value: d.id, label: codeAndName('depot', d) }))}
    />
  )
}

export function TransferListPage() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { hasPermission } = useSession()
  const [depotId, setDepotId] = useState<number | undefined>()
  const columns: TableColumnsType<TransferListItem> = [
    { key: 'number', title: t('documents.fields.number'), dataIndex: 'number', sorter: true, render: (n: string | null) => n ?? t('documents.noNumber') },
    { key: 'docDate', title: t('documents.fields.docDate'), dataIndex: 'docDate', sorter: true, render: formatDate },
    { key: 'from', title: t('stock.transfers.from'), dataIndex: 'fromDepotCode' },
    { key: 'to', title: t('stock.transfers.to'), dataIndex: 'toDepotCode' },
    { key: 'status', title: t('common.status'), render: (_v, row) => <DocumentStatusTag status={row.status} /> },
  ]
  return (
    <DocumentListPage<TransferListItem>
      title={t('stock.transfers.title')}
      queryKey={TRANSFER_LIST_KEY}
      fetchList={stockApi.transfers.list}
      columns={columns}
      filters={{ depotId }}
      filtersNode={<DepotFilter value={depotId} onChange={setDepotId} />}
      searchPlaceholder={t('documents.list.searchNumber')}
      onNew={hasPermission('stock.transfer') ? () => void navigate('/app/stock/transfers/new') : undefined}
      newLabel={t('stock.transfers.new')}
      onOpen={(row) => void navigate(`/app/stock/transfers/${row.id}`)}
    />
  )
}

export function CountListPage() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { hasPermission } = useSession()
  const [depotId, setDepotId] = useState<number | undefined>()
  const [kind, setKind] = useState<CountKind | 'all'>('all')
  const columns: TableColumnsType<CountListItem> = [
    { key: 'number', title: t('documents.fields.number'), dataIndex: 'number', sorter: true, render: (n: string | null) => n ?? t('documents.noNumber') },
    { key: 'docDate', title: t('documents.fields.docDate'), dataIndex: 'docDate', sorter: true, render: formatDate },
    { key: 'kind', title: t('stock.counts.kind'), render: (_v, row) => <Tag>{t(`stock.counts.kinds.${row.kind}`)}</Tag> },
    { key: 'depot', title: t('documents.fields.depot'), dataIndex: 'depotCode' },
    { key: 'status', title: t('common.status'), render: (_v, row) => <DocumentStatusTag status={row.status} /> },
  ]
  return (
    <DocumentListPage<CountListItem>
      title={t('stock.counts.title')}
      queryKey={COUNT_LIST_KEY}
      fetchList={stockApi.counts.list}
      columns={columns}
      dateFilter={false}
      filters={{ depotId, kind: kind === 'all' ? undefined : kind }}
      filtersNode={
        <>
          <DepotFilter value={depotId} onChange={setDepotId} />
          <Segmented<CountKind | 'all'>
            aria-label={t('stock.counts.kind')}
            value={kind}
            onChange={setKind}
            options={[
              { value: 'all', label: t('documents.list.allStatuses') },
              { value: 'INITIAL', label: t('stock.counts.kinds.INITIAL') },
              { value: 'COUNT', label: t('stock.counts.kinds.COUNT') },
            ]}
          />
        </>
      }
      searchPlaceholder={t('documents.list.searchNumber')}
      onNew={hasPermission('stock.count') ? () => void navigate('/app/stock/counts/new') : undefined}
      newLabel={t('stock.counts.new')}
      onOpen={(row) => void navigate(`/app/stock/counts/${row.id}`)}
    />
  )
}
