/**
 * One grouped report screen (Ventes, Marges, Achats, Mouvements de stock): a filter bar (period, "regrouper par",
 * the report's filters), the table of ONE page with the totals row of EVERY page (computed by the server), and
 * « Exporter (Excel) »: the same filters and columns, every row, headers in the user's language.
 * The first filters can come from the URL (?groupBy=DAY&from=...&to=...): the dashboard tiles open the report so.
 */
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Alert, Button, DatePicker, Flex, Select, Table, TreeSelect, Typography, type TableColumnsType } from 'antd'
import dayjs from 'dayjs'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSearchParams } from 'react-router'
import { useSession } from '../auth/session'
import { DEFAULT_PAGE_SIZE, PAGE_SIZE_OPTIONS } from '../crud/listQuery'
import { CustomerSelect, DepotSelect, SupplierSelect } from '../documents/fields'
import { formatDate } from '../format/date'
import { formatAmount, formatDecimal, formatQuantity } from '../format/number'
import { currentLanguage } from '../i18n'
import { errorMessage } from '../i18n/errorMessage'
import { useFamilyTreeOptions } from '../masterdata/options'
import { exportUrl, REPORTS_KEY, reportParams, reportsApi, type ReportFilters } from './api'
import { initialFilters } from './reportLogic'
import type { GroupRow, ReportRow } from './types'
import { systemName, unitCode } from '../i18n/systemLabels'

export type FilterKind = 'depot' | 'customer' | 'supplier' | 'family' | 'moveType'

export type ColumnKind = 'text' | 'amount' | 'quantity' | 'percent' | 'integer'

export interface ReportColumn<R> {
  key: string
  titleKey: string
  kind: ColumnKind
  value: (row: R) => number | string | null | undefined
  /** false = empty in the totals row (quantities of different products do not add up) */
  total?: boolean
}

export interface ReportDefinition<R extends ReportRow> {
  id: string
  titleKey: string
  /** API path, e.g. '/reports/sales' (the export is the same + '.xlsx') */
  endpoint: string
  dimensions: readonly string[]
  defaultDimension: string
  filters: readonly FilterKind[]
  /** the amount columns (the group columns come first, from the dimension) */
  columns: (context: { canSeeCost: boolean }) => ReportColumn<R>[]
  /** optional text under the title */
  noteKey?: string
}

const MOVE_TYPES = ['PURCHASE_IN', 'SALE_RETURN_IN', 'INITIAL_IN', 'ADJUSTMENT_IN', 'TRANSFER_IN',
  'PURCHASE_RETURN_OUT', 'SALE_OUT', 'TRANSFER_OUT', 'ADJUSTMENT_OUT'] as const

const WITH_CODE = new Set(['CUSTOMER', 'PRODUCT', 'DEPOT', 'SUPPLIER'])

function formatCell(kind: ColumnKind, value: number | string | null | undefined): string {
  if (value === null || value === undefined) return ''
  if (typeof value === 'string') return value
  switch (kind) {
    case 'amount':
      return formatAmount(value)
    case 'quantity':
      return formatQuantity(value)
    case 'percent':
      return `${formatDecimal(value, 2, 2)} %`
    case 'integer':
      return formatDecimal(value, 0, 0)
    default:
      return String(value)
  }
}

export function ReportPage<R extends ReportRow>({ definition }: { definition: ReportDefinition<R> }) {
  const { t } = useTranslation()
  const { hasPermission } = useSession()
  const [search] = useSearchParams()
  const [filters, setFilters] = useState<ReportFilters>(() =>
    initialFilters(search, definition.defaultDimension, definition.dimensions),
  )
  const [size, setSize] = useState(DEFAULT_PAGE_SIZE)
  const filterKey = JSON.stringify(filters)
  const [paging, setPaging] = useState({ key: filterKey, page: 0 })
  const page = paging.key === filterKey ? paging.page : 0
  const families = useFamilyTreeOptions()
  const language = currentLanguage()
  const canSeeCost = hasPermission('masterdata.cost.view')

  const query = reportParams(filters, { page, size })
  const report = useQuery({
    queryKey: [...REPORTS_KEY, definition.id, query],
    queryFn: ({ signal }) => reportsApi.page<R>(definition.endpoint, query, signal),
    placeholderData: keepPreviousData,
  })
  const set = (change: Partial<ReportFilters>) => setFilters((current) => ({ ...current, ...change }))
  const dimension = filters.groupBy ?? definition.defaultDimension

  const groupLabel = (row: GroupRow): string => {
    if (row.key === 'none') return t(dimension === 'FAMILY' ? 'reports.noFamily' : 'reports.unknown')
    if (row.key === null) return ''
    switch (dimension) {
      case 'DAY':
        return formatDate(row.key)
      case 'MONTH':
        return dayjs(`${row.key}-01`).format('MM/YYYY')
      case 'TYPE':
        return t(`stock.moveTypes.${row.key}`)
      default:
        if (language === 'ar' && row.labelAr) return row.labelAr
        if (dimension === 'CUSTOMER') return systemName('customer', row.label ?? '', row.code)
        if (dimension === 'DEPOT') return systemName('depot', row.label ?? '', row.code)
        return row.label ?? ''
    }
  }

  const amountColumns = definition.columns({ canSeeCost })
  const withCode = WITH_CODE.has(dimension)
  const withQuantity = dimension === 'PRODUCT' && definition.id !== 'stock-moves'
  const columns: TableColumnsType<R> = [
    ...(withCode ? [{ key: 'code', title: t('fields.code'), render: (_v: unknown, r: R) => r.code ?? '' }] : []),
    { key: 'group', title: t(`reports.dimensions.${dimension}`), render: (_v, r) => groupLabel(r) },
    ...(withQuantity
      ? [{ key: 'quantity', title: t('reports.columns.quantity'), align: 'end' as const,
          render: (_v: unknown, r: R) => (r.quantity === null || r.quantity === undefined ? '' : `${formatQuantity(r.quantity)} ${unitCode(r.unit ?? '')}`) }]
      : []),
    ...(dimension === 'PRODUCT' && definition.id === 'stock-moves'
      ? [{ key: 'unit', title: t('reports.columns.unit'), render: (_v: unknown, r: R) => unitCode(r.unit ?? '') }]
      : []),
    ...amountColumns.map((c) => ({
      key: c.key,
      title: t(c.titleKey),
      align: c.kind === 'text' ? undefined : ('end' as const),
      render: (_v: unknown, r: R) => <span data-cell={c.key}>{formatCell(c.kind, c.value(r))}</span>,
    })),
  ]
  const leading = columns.length - amountColumns.length
  const totals = report.data?.totals

  return (
    <Flex vertical gap={16}>
      <Flex wrap gap={12} align="center" justify="space-between">
        <Typography.Title level={3} style={{ margin: 0 }}>
          {t(definition.titleKey)}
        </Typography.Title>
        <Button href={exportUrl(definition.endpoint, filters, language)} data-export={definition.id}>
          {t('reports.export')}
        </Button>
      </Flex>
      {definition.noteKey && <Typography.Text type="secondary">{t(definition.noteKey)}</Typography.Text>}
      <Flex wrap gap={12} align="center">
        <DatePicker.RangePicker
          aria-label={t('reports.period')}
          format="DD/MM/YYYY"
          allowClear={false}
          value={[dayjs(filters.from), dayjs(filters.to)]}
          onChange={(range) => {
            if (range?.[0] && range[1]) set({ from: range[0].format('YYYY-MM-DD'), to: range[1].format('YYYY-MM-DD') })
          }}
        />
        <Select
          style={{ width: 200 }}
          aria-label={t('reports.groupBy')}
          value={dimension}
          onChange={(groupBy: string) => set({ groupBy })}
          options={definition.dimensions.map((d) => ({ value: d, label: t('reports.groupByOption', { name: t(`reports.dimensions.${d}`) }) }))}
        />
        {definition.filters.includes('depot') && (
          <div style={{ width: 200 }}>
            <DepotSelect allowClear aria-label={t('documents.fields.depot')} placeholder={t('stock.allDepots')}
              value={filters.depotId} onChange={(depotId) => set({ depotId })} />
          </div>
        )}
        {definition.filters.includes('customer') && (
          <div style={{ width: 240 }}>
            <CustomerSelect allowClear aria-label={t('documents.fields.customer')} placeholder={t('reports.allCustomers')}
              value={filters.customerId} onChange={(customerId) => set({ customerId })} />
          </div>
        )}
        {definition.filters.includes('supplier') && (
          <div style={{ width: 240 }}>
            <SupplierSelect allowClear aria-label={t('documents.fields.supplier')} placeholder={t('reports.allSuppliers')}
              value={filters.supplierId} onChange={(supplierId) => set({ supplierId })} />
          </div>
        )}
        {definition.filters.includes('family') && (
          <TreeSelect allowClear style={{ width: 220 }} aria-label={t('products.familyFilter')}
            placeholder={t('products.familyFilter')} treeData={families.options} treeDefaultExpandAll
            value={filters.familyId} onChange={(familyId?: number) => set({ familyId })} />
        )}
        {definition.filters.includes('moveType') && (
          <Select allowClear style={{ width: 200 }} aria-label={t('reports.moveType')} placeholder={t('reports.allMoveTypes')}
            value={filters.moveType} onChange={(moveType?: string) => set({ moveType })}
            options={MOVE_TYPES.map((type) => ({ value: type, label: t(`stock.moveTypes.${type}`) }))} />
        )}
      </Flex>
      {report.error && (
        <Alert type="error" showIcon title={errorMessage(t, report.error)}
          action={<Button size="small" onClick={() => void report.refetch()}>{t('common.retry')}</Button>} />
      )}
      <Table<R>
        rowKey={(r) => String(r.key)}
        size="middle"
        columns={columns}
        dataSource={report.data?.rows ?? []}
        loading={report.isFetching}
        scroll={{ x: 'max-content' }}
        locale={{ emptyText: t('reports.empty') }}
        pagination={{
          current: page + 1,
          pageSize: size,
          total: report.data?.totalRows ?? 0,
          showSizeChanger: true,
          pageSizeOptions: [...PAGE_SIZE_OPTIONS],
          showTotal: (total) => t('reports.rows', { count: total }),
          onChange: (next, nextSize) => {
            setSize(nextSize)
            setPaging({ key: filterKey, page: nextSize !== size ? 0 : next - 1 })
          },
        }}
        summary={() =>
          totals === undefined ? null : (
            <Table.Summary fixed>
              <Table.Summary.Row>
                <Table.Summary.Cell index={0} colSpan={leading}>
                  <strong>{t('reports.totals')}</strong>
                </Table.Summary.Cell>
                {amountColumns.map((c, i) => (
                  <Table.Summary.Cell key={c.key} index={leading + i} align={c.kind === 'text' ? undefined : 'end'}>
                    <strong data-total={c.key}>{c.total === false ? '' : formatCell(c.kind, c.value(totals))}</strong>
                  </Table.Summary.Cell>
                ))}
              </Table.Summary.Row>
            </Table.Summary>
          )
        }
      />
    </Flex>
  )
}
