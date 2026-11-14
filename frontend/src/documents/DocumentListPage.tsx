import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Alert, Button, DatePicker, Empty, Flex, Input, Segmented, Table, Typography, type TableColumnsType } from 'antd'
import type { SorterResult } from 'antd/es/table/interface'
import dayjs from 'dayjs'
import { useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { DEFAULT_PAGE_SIZE, PAGE_SIZE_OPTIONS, type FilterValue, type Page, type SortState } from '../crud/listQuery'
import { buildDocumentQuery, type StatusChoice } from './documentQuery'
import type { DocumentStatus } from './types'
import { useDebouncedValue } from '../crud/useDebouncedValue'
import { errorMessage } from '../i18n/errorMessage'

export interface DocumentListPageProps<Row extends { id: number }> {
  title: string
  /** cache key root; the list is cached under [...queryKey, 'list', query] */
  queryKey: readonly unknown[]
  fetchList: (query: string, signal?: AbortSignal) => Promise<Page<Row>>
  /** a sortable column has `sorter: true` and `key` = the backend sort field (docDate, number, totalTtc...) */
  columns: TableColumnsType<Row>
  /** the screen's own filters (sent as they are) and their controls */
  filters?: Record<string, FilterValue>
  filtersNode?: ReactNode
  /** false for lists without a date filter (counts) */
  dateFilter?: boolean
  searchPlaceholder?: string
  /** shown only when given (the page checks the permission) */
  onNew?: () => void
  newLabel?: string
  onOpen: (row: Row) => void
  /** more toolbar content (a type switch) */
  toolbarExtra?: ReactNode
}

/**
 * THE list screen of documents: search (debounced; our number, the supplier's invoice number...), status
 * (Tous / Brouillons / Validés / Annulés), date range, the screen's filters, server paging + sorting, "Nouveau",
 * row click. Like crud/ListPage but for documents (no archive, a document status instead of active / archived).
 */
export function DocumentListPage<Row extends { id: number; status: DocumentStatus }>(props: DocumentListPageProps<Row>) {
  const { t } = useTranslation()
  const [searchText, setSearchText] = useState('')
  const search = useDebouncedValue(searchText)
  const [status, setStatus] = useState<StatusChoice>('all')
  const [range, setRange] = useState<[string | null, string | null]>([null, null])
  const [size, setSize] = useState(DEFAULT_PAGE_SIZE)
  const [sort, setSort] = useState<SortState | null>(null)

  // back to page 1 when a filter changes (compared while rendering, as in crud/ListPage)
  const resetKey = JSON.stringify([search, status, range, props.filters ?? {}])
  const [paging, setPaging] = useState({ page: 0, key: resetKey })
  const page = paging.key === resetKey ? paging.page : 0

  const query = buildDocumentQuery({
    search,
    status,
    from: range[0],
    to: range[1],
    page,
    size,
    sort,
    filters: props.filters ?? {},
  })
  const list = useQuery({
    queryKey: [...props.queryKey, 'list', query],
    queryFn: ({ signal }) => props.fetchList(query, signal),
    placeholderData: keepPreviousData,
  })

  const columns = props.columns.map((column) =>
    'sorter' in column && column.sorter && column.key !== undefined
      ? { ...column, sortOrder: sort?.field === column.key ? (sort.order === 'asc' ? ('ascend' as const) : ('descend' as const)) : null }
      : column,
  ) as TableColumnsType<Row>

  const statuses: StatusChoice[] = ['all', 'DRAFT', 'VALIDATED', 'CANCELLED']

  return (
    <Flex vertical gap={16}>
      <Flex wrap gap={12} align="center" justify="space-between">
        <Typography.Title level={3} style={{ margin: 0 }}>
          {props.title}
        </Typography.Title>
        <Flex wrap gap={8}>
          {props.toolbarExtra}
          {props.onNew !== undefined && (
            <Button type="primary" onClick={props.onNew}>
              {props.newLabel ?? t('common.new')}
            </Button>
          )}
        </Flex>
      </Flex>

      <Flex wrap gap={12} align="center">
        <Input.Search
          allowClear
          style={{ width: 260 }}
          placeholder={props.searchPlaceholder ?? t('documents.list.search')}
          aria-label={t('list.searchLabel')}
          value={searchText}
          onChange={(event) => setSearchText(event.target.value)}
        />
        <Segmented<StatusChoice>
          aria-label={t('list.statusLabel')}
          value={status}
          onChange={setStatus}
          options={statuses.map((value) => ({
            value,
            label: value === 'all' ? t('documents.list.allStatuses') : t(`documents.status.${value}`),
          }))}
        />
        {props.dateFilter !== false && (
          <DatePicker.RangePicker
            aria-label={t('documents.list.dates')}
            value={[range[0] ? dayjs(range[0]) : null, range[1] ? dayjs(range[1]) : null]}
            allowEmpty={[true, true]}
            onChange={(dates) =>
              setRange([dates?.[0]?.format('YYYY-MM-DD') ?? null, dates?.[1]?.format('YYYY-MM-DD') ?? null])
            }
          />
        )}
        {props.filtersNode}
      </Flex>

      {list.error && (
        <Alert
          type="error"
          showIcon
          title={errorMessage(t, list.error)}
          action={
            <Button size="small" onClick={() => void list.refetch()}>
              {t('common.retry')}
            </Button>
          }
        />
      )}

      <Table<Row>
        rowKey="id"
        size="middle"
        columns={columns}
        dataSource={list.data?.items ?? []}
        loading={list.isFetching}
        scroll={{ x: 'max-content' }}
        locale={{ emptyText: <Empty description={t('list.empty')} /> }}
        rowClassName={(row) => (row.status === 'CANCELLED' ? 'row-archived' : '')}
        onRow={(row) => ({ onClick: () => props.onOpen(row), style: { cursor: 'pointer' } })}
        pagination={{
          current: page + 1,
          pageSize: size,
          total: list.data?.totalItems ?? 0,
          showSizeChanger: true,
          pageSizeOptions: [...PAGE_SIZE_OPTIONS],
          showTotal: (total) => t('list.total', { count: total }),
        }}
        onChange={(pagination, _filters, sorter) => {
          const single = (Array.isArray(sorter) ? sorter[0] : sorter) as SorterResult<Row> | undefined
          const field = single?.columnKey
          const nextSort: SortState | null =
            single?.order && field !== undefined
              ? { field: String(field), order: single.order === 'descend' ? 'desc' : 'asc' }
              : null
          const nextSize = pagination.pageSize ?? size
          const sortChanged = nextSort?.field !== sort?.field || nextSort?.order !== sort?.order
          setSort(nextSort)
          setSize(nextSize)
          setPaging({ key: resetKey, page: sortChanged || nextSize !== size ? 0 : (pagination.current ?? 1) - 1 })
        }}
      />
    </Flex>
  )
}
