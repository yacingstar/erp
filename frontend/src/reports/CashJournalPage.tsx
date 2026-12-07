/**
 * Rapports > Journal de caisse (reports.finance): one cash box, one period. The balance before the period, then
 * every movement (in / out, running balance), every session opening (opening amount) and closing (expected,
 * counted, difference), the totals and the closing balance; « Exporter (Excel) » writes the same rows.
 * The cash boxes come from GET /reports/cash-journal/accounts (reports.finance is enough, prompt 24).
 */
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Alert, Button, DatePicker, Descriptions, Flex, Select, Table, Typography, type TableColumnsType } from 'antd'
import dayjs from 'dayjs'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSearchParams } from 'react-router'
import { useSession } from '../auth/session'
import { DEFAULT_PAGE_SIZE, PAGE_SIZE_OPTIONS } from '../crud/listQuery'
import { formatDateTime } from '../format/date'
import { formatMoney } from '../format/number'
import { currentLanguage } from '../i18n'
import { errorMessage } from '../i18n/errorMessage'
import { exportUrl, REPORTS_KEY, reportParams, reportsApi, type ReportFilters } from './api'
import { currentMonth } from './reportLogic'
import type { CashJournalRow } from './types'
import { codeAndName, systemName } from '../i18n/systemLabels'

export default function CashJournalPage() {
  const { t } = useTranslation()
  const { me } = useSession()
  const [search] = useSearchParams()
  const month = currentMonth()
  const accounts = useQuery({
    queryKey: [...REPORTS_KEY, 'cash-journal', 'accounts'],
    queryFn: ({ signal }) => reportsApi.cashJournalAccounts(signal),
    staleTime: 30_000,
  })
  const cashBoxes = accounts.data ?? []
  const [filters, setFilters] = useState<ReportFilters>({
    from: search.get('from') ?? month.from,
    to: search.get('to') ?? month.to,
    accountId: search.get('accountId') === null ? undefined : Number(search.get('accountId')),
  })
  const accountId = filters.accountId ?? cashBoxes[0]?.id
  const effective = { ...filters, accountId }
  const [size, setSize] = useState(DEFAULT_PAGE_SIZE)
  const filterKey = JSON.stringify(effective)
  const [paging, setPaging] = useState({ key: filterKey, page: 0 })
  const page = paging.key === filterKey ? paging.page : 0
  const query = reportParams(effective, { page, size })
  const journal = useQuery({
    queryKey: [...REPORTS_KEY, 'cash-journal', query],
    queryFn: ({ signal }) => reportsApi.cashJournal(query, signal),
    enabled: accountId !== undefined,
    placeholderData: keepPreviousData,
  })
  const currency = journal.data?.currency ?? me.currentCompany?.currency ?? 'DZD'
  const money = (value: number | null) => (value === null ? '' : formatMoney(value, currency))

  const typeOf = (row: CashJournalRow): string => {
    if (row.rowType !== 'MOVEMENT') return t(`reports.cash.rows.${row.rowType}`)
    const type = row.adjustment ? t('reports.cash.adjustment') : t(`reports.cash.kinds.${row.kind}`)
    return row.reversal ? `${type} — ${t('reports.cash.reversal')}` : type
  }

  const columns: TableColumnsType<CashJournalRow> = [
    { key: 'at', title: t('reports.cash.at'), render: (_v, r) => formatDateTime(r.at) },
    { key: 'type', title: t('reports.cash.type'), render: (_v, r) => typeOf(r) },
    { key: 'label', title: t('reports.cash.label'), render: (_v, r) => r.label ?? '' },
    { key: 'reference', title: t('reports.cash.reference'), render: (_v, r) => [r.paymentNumber, r.partnerName && systemName('customer', r.partnerName)].filter(Boolean).join(' — ') },
    { key: 'in', title: t('reports.cash.in'), align: 'end', render: (_v, r) => money(r.amountIn) },
    { key: 'out', title: t('reports.cash.out'), align: 'end', render: (_v, r) => money(r.amountOut) },
    { key: 'balance', title: t('reports.cash.balance'), align: 'end', render: (_v, r) => (r.rowType === 'MOVEMENT' ? money(r.balance) : '') },
    {
      key: 'session',
      title: t('reports.cash.session'),
      render: (_v, r) =>
        r.rowType === 'SESSION_OPEN'
          ? t('reports.cash.opened', { amount: money(r.openingAmount) })
          : r.rowType === 'SESSION_CLOSE'
            ? t('reports.cash.closed', { expected: money(r.expectedAmount), counted: money(r.countedAmount), difference: money(r.difference) })
            : '',
    },
  ]
  const totals = journal.data?.page.totals

  return (
    <Flex vertical gap={16}>
      <Flex wrap gap={12} align="center" justify="space-between">
        <Typography.Title level={3} style={{ margin: 0 }}>
          {t('reports.cash.title')}
        </Typography.Title>
        {accountId !== undefined && (
          <Button href={exportUrl('/reports/cash-journal', effective, currentLanguage())} data-export="cash-journal">
            {t('reports.export')}
          </Button>
        )}
      </Flex>
      <Flex wrap gap={12} align="center">
        <Select
          style={{ width: 260 }}
          aria-label={t('reports.cash.account')}
          loading={accounts.isFetching}
          value={accountId}
          onChange={(id: number) => setFilters((f) => ({ ...f, accountId: id }))}
          options={cashBoxes.map((a) => ({ value: a.id, label: codeAndName('account', a) }))}
        />
        <DatePicker.RangePicker
          aria-label={t('reports.period')}
          format="DD/MM/YYYY"
          allowClear={false}
          value={[dayjs(filters.from), dayjs(filters.to)]}
          onChange={(range) => {
            if (range?.[0] && range[1]) {
              setFilters((f) => ({ ...f, from: range[0]!.format('YYYY-MM-DD'), to: range[1]!.format('YYYY-MM-DD') }))
            }
          }}
        />
      </Flex>
      {accounts.error && <Alert type="error" showIcon title={errorMessage(t, accounts.error)} />}
      {journal.error && <Alert type="error" showIcon title={errorMessage(t, journal.error)} />}
      {accountId === undefined && !accounts.isFetching && <Alert type="info" showIcon title={t('reports.cash.noCashBox')} />}
      {journal.data && totals && (
        <Descriptions size="small" column={{ xs: 1, sm: 2, lg: 4 }} bordered>
          <Descriptions.Item label={t('reports.cash.openingBalance')}>
            <span data-total="opening">{money(journal.data.openingBalance)}</span>
          </Descriptions.Item>
          <Descriptions.Item label={t('reports.cash.totalIn')}>{money(totals.amountIn)}</Descriptions.Item>
          <Descriptions.Item label={t('reports.cash.totalOut')}>{money(totals.amountOut)}</Descriptions.Item>
          <Descriptions.Item label={t('reports.cash.closingBalance')}>
            <strong data-total="closing">{money(totals.balance)}</strong>
          </Descriptions.Item>
          <Descriptions.Item label={t('reports.cash.differences')}>{money(totals.difference)}</Descriptions.Item>
        </Descriptions>
      )}
      <Table<CashJournalRow>
        rowKey={(r) => JSON.stringify(r)}
        size="middle"
        columns={columns}
        dataSource={journal.data?.page.rows ?? []}
        loading={journal.isFetching}
        scroll={{ x: 'max-content' }}
        locale={{ emptyText: t('reports.empty') }}
        pagination={{
          current: page + 1,
          pageSize: size,
          total: journal.data?.page.totalRows ?? 0,
          showSizeChanger: true,
          pageSizeOptions: [...PAGE_SIZE_OPTIONS],
          showTotal: (total) => t('reports.rows', { count: total }),
          onChange: (next, nextSize) => {
            setSize(nextSize)
            setPaging({ key: filterKey, page: nextSize !== size ? 0 : next - 1 })
          },
        }}
      />
    </Flex>
  )
}
