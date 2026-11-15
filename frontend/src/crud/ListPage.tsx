import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Alert, App, Button, Empty, Flex, Input, Segmented, Table, Typography } from 'antd'
import type { SorterResult } from 'antd/es/table/interface'
import type { TableColumnsType } from 'antd'
import { useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { useSession } from '../auth/session'
import { errorMessage } from '../i18n/errorMessage'
import {
  buildListQuery,
  DEFAULT_PAGE_SIZE,
  PAGE_SIZE_OPTIONS,
  STATUS_FILTERS,
  type FilterValue,
  type Page,
  type SortState,
  type StatusFilter,
} from './listQuery'
import { useDebouncedValue } from './useDebouncedValue'

/** Every master-data row has an id and an `active` flag (false = archived). */
export interface ListRow {
  id: number
  active: boolean
}

export interface ArchiveActions<Row> {
  archive: (id: number) => Promise<unknown>
  unarchive: (id: number) => Promise<unknown>
  /** false = no archive button for this row at all (the COMPTOIR customer). Default: every row. */
  allowed?: (row: Row) => boolean
  /** a text = the button is disabled with this explanation (the default price level). */
  disabledReason?: (row: Row) => string | null
}

export interface ListPageProps<Row extends ListRow> {
  /** page title; leave out when the list sits inside a tab that already has one */
  title?: string
  /** cache key root of the entity (the list is cached under [...queryKey, 'list', query]) */
  queryKey: readonly string[]
  /** `createCrud(...).fetchList`: returns a Page (paged list) or an array (small list) */
  fetchList: (query: string, signal?: AbortSignal) => Promise<Page<Row> | Row[]>
  /**
   * antd columns. A column the user can sort by has `sorter: true` and `key` = the backend sort field
   * (e.g. key 'nameFr'). Add `activeColumn(t)` to show the Actif / Archivé tag.
   */
  columns: TableColumnsType<Row>
  /** permission that shows "Nouveau" and the archive action, e.g. 'masterdata.edit' */
  editPermission: string
  /** false for small lists the backend does not page (TVA, units, levels, depots, brackets). Default true. */
  paged?: boolean
  /** false when the endpoint has no `q` search (families tree, stamp duty). Default true. */
  searchable?: boolean
  searchPlaceholder?: string
  /** extra filters of the screen (familyId, wilaya...), sent as query parameters; changing them goes back to page 1 */
  filters?: Record<string, FilterValue>
  /** the controls that change `filters` (selects), shown next to the search box */
  filtersNode?: ReactNode
  /** more buttons in the toolbar (the "Importer" button) */
  toolbarExtra?: ReactNode
  newLabel?: string
  onNew?: () => void
  /** a row was clicked */
  onOpen: (row: Row) => void
  archive?: ArchiveActions<Row>
  /** the name of a row, for the archive confirmation ("Archiver « Riz 5kg » ?") */
  rowLabel: (row: Row) => string
  /** something above the table (a note) */
  note?: ReactNode
  /** translation keys of the status filter: `${statusLabelKey}.active|archived|all` (users: Actifs / Inactifs). */
  statusLabelKey?: string
}

/**
 * THE list screen of master data. It owns: the search box (debounced), the status filter (Actifs / Archivés / Tous),
 * server paging and sorting (antd Table), the "Nouveau" button (only with the edit permission), row click, and the
 * archive / unarchive action with a confirmation. The page that uses it supplies the columns, the fetch function
 * and what to do on "Nouveau" / row click (open an <EntityDrawer>).
 *
 * All the state of the list (search, status, page, size, sort) lives here; the query string is built by
 * buildListQuery (listQuery.ts) and the result is cached by TanStack Query under [...queryKey, 'list', query].
 */
export function ListPage<Row extends ListRow>(props: ListPageProps<Row>) {
  const { t } = useTranslation()
  const { modal, message } = App.useApp()
  const { hasPermission } = useSession()
  const canEdit = hasPermission(props.editPermission)
  const paged = props.paged ?? true
  const searchable = props.searchable ?? true

  const [searchText, setSearchText] = useState('')
  const search = useDebouncedValue(searchText)
  const [status, setStatus] = useState<StatusFilter>('active')
  const [size, setSize] = useState(DEFAULT_PAGE_SIZE)
  const [sort, setSort] = useState<SortState | null>(null)

  // Page 1 again whenever the search, the status or an extra filter changes. Done by comparing keys while
  // rendering (not in an effect), so the old page is never requested with the new filter.
  const resetKey = JSON.stringify([search, status, props.filters ?? {}])
  const [paging, setPaging] = useState({ page: 0, key: resetKey })
  const page = paging.key === resetKey ? paging.page : 0

  const query = buildListQuery({ search, status, page, size, sort, filters: props.filters ?? {} }, { paged })
  const list = useQuery({
    queryKey: [...props.queryKey, 'list', query],
    queryFn: ({ signal }) => props.fetchList(query, signal),
    placeholderData: keepPreviousData,
  })

  const result = list.data
  const rows = result === undefined ? [] : Array.isArray(result) ? result : result.items
  const totalItems = result === undefined ? 0 : Array.isArray(result) ? result.length : result.totalItems

  function confirmArchive(row: Row) {
    const archiving = row.active
    const name = props.rowLabel(row)
    modal.confirm({
      title: t(archiving ? 'list.archiveTitle' : 'list.unarchiveTitle', { name }),
      content: t(archiving ? 'list.archiveText' : 'list.unarchiveText'),
      okText: t(archiving ? 'common.archive' : 'common.unarchive'),
      cancelText: t('common.cancel'),
      okButtonProps: archiving ? { danger: true } : undefined,
      onOk: async () => {
        try {
          await (archiving ? props.archive!.archive(row.id) : props.archive!.unarchive(row.id))
          void message.success(t(archiving ? 'list.archived' : 'list.unarchived'))
        } catch (error) {
          void message.error(errorMessage(t, error))
        }
      },
    })
  }

  const sortedColumns = props.columns.map((column) =>
    'sorter' in column && column.sorter && column.key !== undefined
      ? { ...column, sortOrder: sort?.field === column.key ? (sort.order === 'asc' ? ('ascend' as const) : ('descend' as const)) : null }
      : column,
  ) as TableColumnsType<Row>

  const archive = props.archive
  if (canEdit && archive !== undefined) {
    sortedColumns.push({
      key: 'archive-action',
      width: 120,
      render: (_value, row) => {
        if (archive.allowed?.(row) === false) return null
        const reason = archive.disabledReason?.(row) ?? null
        return (
          <Button
            size="small"
            type="link"
            danger={row.active}
            disabled={reason !== null}
            title={reason ?? undefined}
            onClick={(event) => {
              event.stopPropagation() // do not also open the row
              confirmArchive(row)
            }}
          >
            {t(row.active ? 'common.archive' : 'common.unarchive')}
          </Button>
        )
      },
    })
  }

  return (
    <Flex vertical gap={16}>
      {props.title !== undefined && (
        <Typography.Title level={3} style={{ margin: 0 }}>
          {props.title}
        </Typography.Title>
      )}
      {props.note}

      <Flex wrap gap={12} align="center" justify="space-between">
        <Flex wrap gap={12} align="center">
          {searchable && (
            <Input.Search
              allowClear
              style={{ width: 280 }}
              placeholder={props.searchPlaceholder ?? t('list.search')}
              aria-label={t('list.searchLabel')}
              value={searchText}
              onChange={(event) => setSearchText(event.target.value)}
            />
          )}
          <Segmented<StatusFilter>
            aria-label={t('list.statusLabel')}
            value={status}
            onChange={setStatus}
            options={STATUS_FILTERS.map((value) => ({ value, label: t(`${props.statusLabelKey ?? 'list.status'}.${value}`) }))}
          />
          {props.filtersNode}
        </Flex>
        <Flex wrap gap={8}>
          {props.toolbarExtra}
          {canEdit && props.onNew !== undefined && (
            <Button type="primary" onClick={props.onNew}>
              {props.newLabel ?? t('common.new')}
            </Button>
          )}
        </Flex>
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
        columns={sortedColumns}
        dataSource={rows}
        loading={list.isFetching}
        scroll={{ x: 'max-content' }}
        locale={{ emptyText: <Empty description={t('list.empty')} /> }}
        rowClassName={(row) => (row.active ? '' : 'row-archived')}
        onRow={(row) => ({ onClick: () => props.onOpen(row), style: { cursor: 'pointer' } })}
        pagination={
          paged
            ? {
                current: page + 1,
                pageSize: size,
                total: totalItems,
                showSizeChanger: true,
                pageSizeOptions: [...PAGE_SIZE_OPTIONS],
                showTotal: (total) => t('list.total', { count: total }),
              }
            : false
        }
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
          // a new sort order or page size starts again at page 1
          setPaging({ key: resetKey, page: sortChanged || nextSize !== size ? 0 : (pagination.current ?? 1) - 1 })
        }}
      />
    </Flex>
  )
}
