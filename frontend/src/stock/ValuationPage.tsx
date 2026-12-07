import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Alert, Card, Flex, Select, Statistic, Table, Typography, type TableColumnsType } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSession } from '../auth/session'
import { DEFAULT_PAGE_SIZE, PAGE_SIZE_OPTIONS } from '../crud/listQuery'
import { formatMoney, formatQuantity } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import { queryOf, stockApi, STOCK_KEY } from './api'
import type { ValuationItem } from './types'
import { codeAndName, unitCode } from '../i18n/systemLabels'

/**
 * Stock > Valorisation: quantity x CMUP per product (all depots or one), and the total value of ALL products.
 * Only with stock.view AND masterdata.cost.view (menu entry, route guard and backend).
 */
export default function ValuationPage() {
  const { t } = useTranslation()
  const { me } = useSession()
  const [depotId, setDepotId] = useState<number | undefined>()
  const [paging, setPaging] = useState({ page: 0, size: DEFAULT_PAGE_SIZE, depotId: undefined as number | undefined })
  const page = paging.depotId === depotId ? paging.page : 0
  const currency = me.currentCompany?.currency ?? 'DZD'

  const query = queryOf({ depotId, page, size: paging.size })
  const valuation = useQuery({
    queryKey: [...STOCK_KEY, 'valuation', query],
    queryFn: ({ signal }) => stockApi.valuation(query, signal),
    placeholderData: keepPreviousData,
  })

  const columns: TableColumnsType<ValuationItem> = [
    { key: 'code', title: t('fields.code'), dataIndex: 'productCode' },
    { key: 'name', title: t('products.designation'), dataIndex: 'nameFr' },
    { key: 'qty', title: t('stock.levels.quantity'), align: 'end', render: (_v, row) => `${formatQuantity(row.quantity)} ${unitCode(row.baseUnitCode)}` },
    { key: 'cmup', title: t('stock.valuation.cmup'), align: 'end', render: (_v, row) => formatMoney(row.cmup, currency, 'price') },
    { key: 'value', title: t('stock.valuation.value'), align: 'end', render: (_v, row) => formatMoney(row.value, currency) },
  ]

  return (
    <Flex vertical gap={16}>
      <Typography.Title level={3} style={{ margin: 0 }}>
        {t('stock.valuation.title')}
      </Typography.Title>
      <Flex wrap gap={16} align="center" justify="space-between">
        <Select
          allowClear
          style={{ width: 240 }}
          aria-label={t('documents.fields.depot')}
          placeholder={t('stock.allDepots')}
          value={depotId}
          onChange={setDepotId}
          options={me.depots.map((d) => ({ value: d.id, label: codeAndName('depot', d) }))}
        />
        <Card size="small">
          <Statistic
            title={t('stock.valuation.total')}
            value={valuation.data === undefined ? '' : formatMoney(valuation.data.totalValue, currency)}
          />
        </Card>
      </Flex>
      {valuation.error && <Alert type="error" showIcon title={errorMessage(t, valuation.error)} />}
      <Typography.Text type="secondary">{t('stock.valuation.help')}</Typography.Text>
      <Table<ValuationItem>
        rowKey="productId"
        size="middle"
        columns={columns}
        dataSource={valuation.data?.items ?? []}
        loading={valuation.isFetching}
        scroll={{ x: 'max-content' }}
        pagination={{
          current: page + 1,
          pageSize: paging.size,
          total: valuation.data?.totalItems ?? 0,
          showSizeChanger: true,
          pageSizeOptions: [...PAGE_SIZE_OPTIONS],
          showTotal: (total) => t('list.total', { count: total }),
          onChange: (next, size) => setPaging({ page: size !== paging.size ? 0 : next - 1, size, depotId }),
        }}
      />
    </Flex>
  )
}
