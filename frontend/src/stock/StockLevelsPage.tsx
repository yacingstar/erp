import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Alert, Button, Flex, Input, Select, Switch, Table, Tag, TreeSelect, Typography, type TableColumnsType } from 'antd'
import dayjs from 'dayjs'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useSearchParams } from 'react-router'
import { useSession } from '../auth/session'
import { DEFAULT_PAGE_SIZE, PAGE_SIZE_OPTIONS } from '../crud/listQuery'
import { useDebouncedValue } from '../crud/useDebouncedValue'
import { formatDate } from '../format/date'
import { formatQuantity } from '../format/number'
import { currentLanguage } from '../i18n'
import { errorMessage } from '../i18n/errorMessage'
import { useFamilyTreeOptions } from '../masterdata/options'
import { queryOf, stockApi, STOCK_KEY } from './api'
import type { LevelItem, LotQuantity } from './types'
import { codeAndName, unitCode } from '../i18n/systemLabels'

/**
 * Stock > Niveaux: quantity per depot + product (sum of its lots), filters depot / family / "sous le minimum" / q
 * (code, name, barcode). Rows below the minimum are highlighted (class "row-below-min"); with the filter, products
 * that never had stock in a depot are listed too (quantity 0). The lots (and their expiry: expired ones in red)
 * open under the row. Needs stock.view.
 */
export default function StockLevelsPage() {
  const { t } = useTranslation()
  const { me } = useSession()
  const families = useFamilyTreeOptions()
  const [text, setText] = useState('')
  const q = useDebouncedValue(text)
  const [depotId, setDepotId] = useState<number | undefined>()
  const [familyId, setFamilyId] = useState<number | undefined>()
  // ?belowMin=1: opened from the dashboard tile « Produits sous le minimum »
  const [search] = useSearchParams()
  const [belowMin, setBelowMin] = useState(search.get('belowMin') === '1')
  const [size, setSize] = useState(DEFAULT_PAGE_SIZE)
  const filterKey = JSON.stringify([q, depotId, familyId, belowMin])
  const [paging, setPaging] = useState({ key: filterKey, page: 0 })
  const page = paging.key === filterKey ? paging.page : 0

  const query = queryOf({ depotId, familyId, belowMin, q: q.trim(), page, size })
  const levels = useQuery({
    queryKey: [...STOCK_KEY, 'levels', query],
    queryFn: ({ signal }) => stockApi.levels(query, signal),
    placeholderData: keepPreviousData,
  })
  const arabic = currentLanguage() === 'ar'

  const columns: TableColumnsType<LevelItem> = [
    { key: 'code', title: t('fields.code'), dataIndex: 'productCode' },
    { key: 'name', title: t('products.designation'), render: (_v, row) => (arabic && row.nameAr ? row.nameAr : row.nameFr) },
    { key: 'depot', title: t('documents.fields.depot'), dataIndex: 'depotCode' },
    {
      key: 'quantity',
      title: t('stock.levels.quantity'),
      align: 'end',
      render: (_v, row) => (
        <span data-quantity={row.productCode}>
          {formatQuantity(row.quantity)} {unitCode(row.baseUnitCode)}
        </span>
      ),
    },
    {
      key: 'min',
      title: t('products.minStock'),
      align: 'end',
      render: (_v, row) => (
        <>
          {formatQuantity(row.minStock)}
          {row.belowMin && (
            <Tag color="red" style={{ marginInlineStart: 8 }}>
              {t('stock.levels.belowMinTag')}
            </Tag>
          )}
        </>
      ),
    },
    {
      key: 'card',
      render: (_v, row) => (
        <Link to={`/app/stock/card?productId=${row.productId}&depotId=${row.depotId}`}>{t('stock.levels.openCard')}</Link>
      ),
    },
  ]

  return (
    <Flex vertical gap={16}>
      <Typography.Title level={3} style={{ margin: 0 }}>
        {t('stock.levels.title')}
      </Typography.Title>
      <Flex wrap gap={12} align="center">
        <Input.Search
          allowClear
          style={{ width: 260 }}
          aria-label={t('list.searchLabel')}
          placeholder={t('products.searchPlaceholder')}
          value={text}
          onChange={(event) => setText(event.target.value)}
        />
        <Select
          allowClear
          style={{ width: 220 }}
          aria-label={t('documents.fields.depot')}
          placeholder={t('stock.allDepots')}
          value={depotId}
          onChange={setDepotId}
          options={me.depots.map((d) => ({ value: d.id, label: codeAndName('depot', d) }))}
        />
        <TreeSelect
          allowClear
          style={{ width: 220 }}
          aria-label={t('products.familyFilter')}
          placeholder={t('products.familyFilter')}
          treeData={families.options}
          treeDefaultExpandAll
          value={familyId}
          onChange={setFamilyId}
        />
        <Flex gap={6} align="center">
          <Switch checked={belowMin} onChange={setBelowMin} aria-label={t('stock.levels.belowMin')} />
          <Typography.Text>{t('stock.levels.belowMin')}</Typography.Text>
        </Flex>
      </Flex>
      {levels.error && (
        <Alert
          type="error"
          showIcon
          title={errorMessage(t, levels.error)}
          action={<Button size="small" onClick={() => void levels.refetch()}>{t('common.retry')}</Button>}
        />
      )}
      <Table<LevelItem>
        rowKey={(row) => `${row.depotId}:${row.productId}`}
        size="middle"
        columns={columns}
        dataSource={levels.data?.items ?? []}
        loading={levels.isFetching}
        scroll={{ x: 'max-content' }}
        rowClassName={(row) => (row.belowMin ? 'row-below-min' : '')}
        expandable={{
          rowExpandable: (row) => row.lots.length > 0,
          expandedRowRender: (row) => <LotsTable lots={row.lots} unit={unitCode(row.baseUnitCode)} />,
        }}
        pagination={{
          current: page + 1,
          pageSize: size,
          total: levels.data?.totalItems ?? 0,
          showSizeChanger: true,
          pageSizeOptions: [...PAGE_SIZE_OPTIONS],
          showTotal: (total) => t('list.total', { count: total }),
          onChange: (next, nextSize) => {
            setSize(nextSize)
            setPaging({ key: filterKey, page: nextSize !== size ? 0 : next - 1 })
          },
        }}
      />
    </Flex>
  )
}

function LotsTable({ lots, unit }: { lots: LotQuantity[]; unit: string }) {
  const { t } = useTranslation()
  const today = dayjs().format('YYYY-MM-DD')
  return (
    <Table<LotQuantity>
      rowKey="lotId"
      size="small"
      pagination={false}
      dataSource={lots}
      columns={[
        { key: 'lot', title: t('documents.lines.lotNumber'), dataIndex: 'lotNumber' },
        {
          key: 'expiry',
          title: t('documents.lines.expiry'),
          render: (_v, lot) =>
            lot.expiryDate === null ? (
              '—'
            ) : (
              <Typography.Text type={lot.expiryDate < today ? 'danger' : undefined}>
                {formatDate(lot.expiryDate)}
                {lot.expiryDate < today ? ` (${t('stock.levels.expired')})` : ''}
              </Typography.Text>
            ),
        },
        { key: 'qty', title: t('stock.levels.quantity'), align: 'end', render: (_v, lot) => `${formatQuantity(lot.quantity)} ${unit}` },
      ]}
    />
  )
}
