/**
 * Paramètres > Journal d'audit (platform.audit.view, prompt 24): who changed what and when, newest first. Filters:
 * user, entity (the table), its id, action, period (default: the current month). A row opens a drawer with every
 * field, before → after. Read-only.
 */
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Alert, DatePicker, Drawer, Flex, Input, Select, Table, Tag, Typography, type TableColumnsType } from 'antd'
import dayjs from 'dayjs'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { DEFAULT_PAGE_SIZE, PAGE_SIZE_OPTIONS } from '../crud/listQuery'
import { formatDateTime } from '../format/date'
import { errorMessage } from '../i18n/errorMessage'
import { auditApi, auditChanges, auditQuery, auditValueText, type AuditEntry, type AuditFilters } from './auditApi'

export default function AuditPage() {
  const { t, i18n } = useTranslation()
  const [filters, setFilters] = useState<AuditFilters>({})
  const [page, setPage] = useState(0)
  const [size, setSize] = useState(DEFAULT_PAGE_SIZE)
  const [selected, setSelected] = useState<AuditEntry | null>(null)
  const options = useQuery({ queryKey: ['settings', 'audit', 'options'], queryFn: ({ signal }) => auditApi.options(signal) })
  const query = auditQuery(filters, page, size)
  const list = useQuery({
    queryKey: ['settings', 'audit', 'list', query],
    queryFn: ({ signal }) => auditApi.list(query, signal),
    placeholderData: keepPreviousData,
  })
  const change = (patch: Partial<AuditFilters>) => {
    setFilters((f) => ({ ...f, ...patch }))
    setPage(0)
  }
  /** a known code has its text (« Modification des prix »), an unknown one is shown as is */
  const label = (group: 'actions' | 'entities', code: string) => t(`audit.${group}.${code}`, { defaultValue: code })

  const columns: TableColumnsType<AuditEntry> = [
    { key: 'at', title: t('audit.at'), render: (_v, e) => formatDateTime(e.at) },
    { key: 'user', title: t('audit.user'), render: (_v, e) => e.userName ?? t('audit.platform') },
    { key: 'company', title: t('audit.company'), render: (_v, e) => e.companyName ?? t('audit.tenantLevel') },
    { key: 'action', title: t('audit.action'), render: (_v, e) => <Tag>{label('actions', e.action)}</Tag> },
    { key: 'entity', title: t('audit.entity'), render: (_v, e) => `${label('entities', e.entityType)} #${e.entityId}` },
    {
      key: 'summary',
      title: t('audit.changes'),
      render: (_v, e) => {
        const changes = auditChanges(e)
        return t('audit.fieldsCount', { count: changes.length })
      },
    },
  ]

  return (
    <Flex vertical gap={16}>
      <Typography.Title level={3} style={{ margin: 0 }}>
        {t('audit.title')}
      </Typography.Title>
      <Flex wrap gap={12} align="center">
        <Select
          allowClear
          style={{ width: 220 }}
          aria-label={t('audit.user')}
          placeholder={t('audit.allUsers')}
          value={filters.userId}
          onChange={(userId?: number) => change({ userId })}
          options={(options.data?.users ?? []).map((u) => ({ value: u.id, label: u.name }))}
        />
        <Select
          allowClear
          style={{ width: 200 }}
          aria-label={t('audit.entity')}
          placeholder={t('audit.allEntities')}
          value={filters.entityType}
          onChange={(entityType?: string) => change({ entityType })}
          options={(options.data?.entityTypes ?? []).map((code) => ({ value: code, label: label('entities', code) }))}
        />
        <Input
          style={{ width: 120 }}
          aria-label={t('audit.entityId')}
          placeholder={t('audit.entityId')}
          inputMode="numeric"
          allowClear
          onChange={(event) => {
            const value = Number(event.target.value)
            change({ entityId: event.target.value.trim() === '' || !Number.isInteger(value) || value <= 0 ? undefined : value })
          }}
        />
        <Select
          allowClear
          showSearch
          style={{ width: 260 }}
          aria-label={t('audit.action')}
          placeholder={t('audit.allActions')}
          value={filters.action}
          onChange={(action?: string) => change({ action })}
          options={(options.data?.actions ?? []).map((code) => ({ value: code, label: label('actions', code) }))}
        />
        <DatePicker.RangePicker
          aria-label={t('audit.period')}
          value={filters.from !== undefined && filters.to !== undefined ? [dayjs(filters.from), dayjs(filters.to)] : null}
          onChange={(range) =>
            change(
              range?.[0] && range[1]
                ? { from: range[0].format('YYYY-MM-DD'), to: range[1].format('YYYY-MM-DD') }
                : { from: undefined, to: undefined },
            )
          }
        />
      </Flex>
      {filters.from === undefined && <Typography.Text type="secondary">{t('audit.defaultPeriod')}</Typography.Text>}
      {list.error && <Alert type="error" showIcon title={errorMessage(t, list.error)} />}
      <Table<AuditEntry>
        rowKey="id"
        size="small"
        loading={list.isFetching}
        dataSource={list.data?.items ?? []}
        columns={columns}
        scroll={{ x: 'max-content' }}
        onRow={(entry) => ({ onClick: () => setSelected(entry), style: { cursor: 'pointer' } })}
        locale={{ emptyText: t('audit.empty') }}
        pagination={{
          current: page + 1,
          pageSize: size,
          total: list.data?.totalItems ?? 0,
          showSizeChanger: true,
          pageSizeOptions: [...PAGE_SIZE_OPTIONS],
          onChange: (p, s) => {
            setPage(s === size ? p - 1 : 0)
            setSize(s)
          },
        }}
      />
      <Drawer
        open={selected !== null}
        onClose={() => setSelected(null)}
        title={selected === null ? '' : `${label('actions', selected.action)} — ${formatDateTime(selected.at)}`}
        size={640}
        placement={i18n.dir() === 'rtl' ? 'left' : 'right'}
        styles={{ wrapper: { maxWidth: '100vw' } }}
      >
        {selected !== null && (
          <Flex vertical gap={12}>
            <Typography.Text>
              {t('audit.by', { user: selected.userName ?? t('audit.platform') })} ·{' '}
              {label('entities', selected.entityType)} #{selected.entityId}
            </Typography.Text>
            <Table
              rowKey="field"
              size="small"
              pagination={false}
              dataSource={auditChanges(selected)}
              columns={[
                { key: 'field', title: t('audit.field'), dataIndex: 'field' },
                { key: 'before', title: t('audit.before'), render: (_v, c) => auditValueText(c.before) },
                { key: 'after', title: t('audit.after'), render: (_v, c) => <strong>{auditValueText(c.after)}</strong> },
              ]}
            />
          </Flex>
        )}
      </Drawer>
    </Flex>
  )
}
