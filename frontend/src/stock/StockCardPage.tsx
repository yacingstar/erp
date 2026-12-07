import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Alert, Card, DatePicker, Descriptions, Empty, Flex, Select, Table, Tag, Typography, type TableColumnsType } from 'antd'
import dayjs from 'dayjs'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useSearchParams } from 'react-router'
import { useSession } from '../auth/session'
import { DEFAULT_PAGE_SIZE } from '../crud/listQuery'
import { ScanField } from '../documents/ScanField'
import { formatDateTime } from '../format/date'
import { formatPrice, formatQuantity } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import { queryOf, stockApi, STOCK_KEY } from './api'
import { documentLink } from './documentLink'
import type { CardMove, DepotQuantity } from './types'
import { codeAndName, unitCode } from '../i18n/systemLabels'

/**
 * Stock > Fiche article: every move of one product, oldest first, with the running balance of its depot (the real
 * quantity right after the move, moves before the date range included), opening / closing balances, the source
 * document (link). Product chosen with the "Scanner / code" field; filters depot and dates (in the URL, so a link
 * from the levels page opens the right card). Unit cost only with masterdata.cost.view.
 */
export default function StockCardPage() {
  const { t } = useTranslation()
  const { me, hasPermission } = useSession()
  const [params, setParams] = useSearchParams()
  const productId = Number(params.get('productId')) || null
  const depotId = Number(params.get('depotId')) || undefined
  const from = params.get('from')
  const to = params.get('to')
  const [page, setPage] = useState(0)
  const showCost = hasPermission('masterdata.cost.view')

  function set(values: Record<string, string | number | null | undefined>) {
    const next = new URLSearchParams(params)
    for (const [name, value] of Object.entries(values)) {
      if (value === null || value === undefined || value === '') next.delete(name)
      else next.set(name, String(value))
    }
    setParams(next, { replace: true })
    setPage(0)
  }

  const query = queryOf({ depotId, from, to, page, size: DEFAULT_PAGE_SIZE })
  const card = useQuery({
    queryKey: [...STOCK_KEY, 'card', productId, query],
    queryFn: ({ signal }) => stockApi.card(productId as number, query, signal),
    enabled: productId !== null,
    placeholderData: keepPreviousData,
  })

  const columns: TableColumnsType<CardMove> = [
    { key: 'date', title: t('stock.card.date'), render: (_v, m) => formatDateTime(m.moveDate) },
    { key: 'depot', title: t('documents.fields.depot'), dataIndex: 'depotCode' },
    {
      key: 'type',
      title: t('stock.card.moveType'),
      render: (_v, m) => (
        <>
          {t(`stock.moveTypes.${m.moveType}`, { defaultValue: m.moveType })}
          {m.reversalOfMoveId !== undefined && <Tag style={{ marginInlineStart: 6 }}>{t('stock.card.reversal')}</Tag>}
        </>
      ),
    },
    {
      key: 'document',
      title: t('stock.card.document'),
      render: (_v, m) => {
        const link = documentLink(m.source)
        const label = m.source.number ?? t('documents.noNumber')
        return link === null ? label : <Link to={link}>{label}</Link>
      },
    },
    { key: 'lot', title: t('documents.lines.lot'), render: (_v, m) => m.lotNumber ?? '' },
    {
      key: 'in',
      title: t('stock.card.in'),
      align: 'end',
      render: (_v, m) => (m.quantity > 0 ? formatQuantity(m.quantity) : ''),
    },
    {
      key: 'out',
      title: t('stock.card.out'),
      align: 'end',
      render: (_v, m) => (m.quantity < 0 ? formatQuantity(-m.quantity) : ''),
    },
    { key: 'balance', title: t('stock.card.balance'), align: 'end', render: (_v, m) => <strong>{formatQuantity(m.balance)}</strong> },
    ...(showCost
      ? [{ key: 'cost', title: t('stock.card.unitCost'), align: 'end' as const, render: (_v: unknown, m: CardMove) => formatPrice(m.unitCost) }]
      : []),
  ]

  const balances = (list: DepotQuantity[]) =>
    list.length === 0 ? '—' : list.map((b) => t('stock.card.depotBalance', { depot: b.depotCode, quantity: formatQuantity(b.quantity) })).join(' · ')

  return (
    <Flex vertical gap={16}>
      <Typography.Title level={3} style={{ margin: 0 }}>
        {t('stock.card.title')}
      </Typography.Title>
      <Flex wrap gap={12} align="start">
        <div style={{ width: 360 }}>
          <ScanField onProduct={(result) => set({ productId: result.productId })} />
        </div>
        <Select
          allowClear
          style={{ width: 220 }}
          aria-label={t('documents.fields.depot')}
          placeholder={t('stock.allDepots')}
          value={depotId}
          onChange={(value?: number) => set({ depotId: value })}
          options={me.depots.map((d) => ({ value: d.id, label: codeAndName('depot', d) }))}
        />
        <DatePicker.RangePicker
          aria-label={t('documents.list.dates')}
          allowEmpty={[true, true]}
          value={[from ? dayjs(from) : null, to ? dayjs(to) : null]}
          onChange={(dates) => set({ from: dates?.[0]?.format('YYYY-MM-DD'), to: dates?.[1]?.format('YYYY-MM-DD') })}
        />
      </Flex>

      {productId === null ? (
        <Empty description={t('stock.card.chooseProduct')} />
      ) : card.error ? (
        <Alert type="error" showIcon title={errorMessage(t, card.error)} />
      ) : (
        <>
          {card.data !== undefined && (
            <Card size="small">
              <Descriptions
                size="small"
                column={{ xs: 1, md: 3 }}
                items={[
                  { key: 'product', label: t('documents.lines.product'), children: `${card.data.productCode} — ${card.data.nameFr} (${unitCode(card.data.baseUnitCode)})` },
                  ...(card.data.from !== null ? [{ key: 'opening', label: t('stock.card.opening'), children: balances(card.data.openingBalances) }] : []),
                  { key: 'closing', label: t('stock.card.closing'), children: <span data-testid="closing">{balances(card.data.closingBalances)}</span> },
                ]}
              />
            </Card>
          )}
          <Table<CardMove>
            rowKey="id"
            size="small"
            columns={columns}
            dataSource={card.data?.moves.items ?? []}
            loading={card.isFetching}
            scroll={{ x: 'max-content' }}
            pagination={{
              current: page + 1,
              pageSize: DEFAULT_PAGE_SIZE,
              total: card.data?.moves.totalItems ?? 0,
              showSizeChanger: false,
              onChange: (next) => setPage(next - 1),
            }}
          />
        </>
      )}
    </Flex>
  )
}
