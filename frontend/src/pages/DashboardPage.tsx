/**
 * Tableau de bord: ONE call (GET /api/dashboard). Each tile is shown only when the backend sent it (the user has its
 * permission, report 23) and opens the matching screen. Below the tiles: the sales of the last 30 days (bar chart,
 * Chart.js loaded lazily: its own chunk) and the top 5 products / customers of the month.
 */
import { useQuery } from '@tanstack/react-query'
import { Alert, Card, Col, Flex, Row, Spin, Table, Typography, theme } from 'antd'
import { lazy, Suspense, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import { useSession } from '../auth/session'
import { formatDate } from '../format/date'
import { currencySymbol, formatDecimal, formatMoney, formatQuantity } from '../format/number'
import { currentLanguage } from '../i18n'
import { errorMessage } from '../i18n/errorMessage'
import { companyName } from '../layout/companyName'
import { DASHBOARD_KEY, reportsApi } from '../reports/api'
import { changeVersusLastYear } from '../reports/reportLogic'
import type { Dashboard, TopRow } from '../reports/types'
import { systemName, unitCode } from '../i18n/systemLabels'

const SalesChart = lazy(() => import('../reports/SalesChart'))

function Tile({ id, title, value, extra, to }: { id: string; title: string; value: string; extra?: ReactNode; to: string }) {
  return (
    <Col xs={24} sm={12} lg={8} xl={6}>
      <Link to={to} data-tile={id} style={{ display: 'block', height: '100%' }}>
        <Card hoverable size="small" style={{ height: '100%' }}>
          <Typography.Text type="secondary">{title}</Typography.Text>
          <div style={{ fontSize: 22, fontWeight: 600, margin: '4px 0' }} data-value={id}>
            {value}
          </div>
          {extra !== undefined && <Typography.Text type="secondary">{extra}</Typography.Text>}
        </Card>
      </Link>
    </Col>
  )
}

export default function DashboardPage() {
  const { t } = useTranslation()
  const { me, hasPermission } = useSession()
  const { token } = theme.useToken()
  const dashboard = useQuery({ queryKey: [...DASHBOARD_KEY], queryFn: ({ signal }) => reportsApi.dashboard(signal) })
  const currency = me.currentCompany?.currency ?? 'DZD'
  const money = (value: number) => formatMoney(value, currency)
  const d = dashboard.data
  const rtl = currentLanguage() === 'ar'

  return (
    <Flex vertical gap={16}>
      <div>
        <Typography.Title level={3} style={{ margin: 0 }}>
          {t('dashboard.welcome', { name: me.user.fullName })}
        </Typography.Title>
        {me.currentCompany && (
          <Typography.Text type="secondary">{t('dashboard.company', { company: companyName(me.currentCompany) })}</Typography.Text>
        )}
      </div>
      {dashboard.error && <Alert type="error" showIcon title={errorMessage(t, dashboard.error)} />}
      {dashboard.isPending && <Spin />}
      {d && <Tiles d={d} money={money} />}
      {d?.salesPerDay && (
        <Card
          size="small"
          title={t('dashboard.chartTitle')}
          extra={
            hasPermission('reports.sales') ? (
              <Link to={`/app/reports/sales?groupBy=DAY&from=${d.salesPerDay[0]?.day ?? d.today}&to=${d.today}`}>
                {t('dashboard.openReport')}
              </Link>
            ) : undefined
          }
        >
          <Suspense fallback={<Spin />}>
            <SalesChart
              days={d.salesPerDay}
              rtl={rtl}
              label={t('dashboard.salesHt')}
              currencySymbol={currencySymbol(currency)}
              color={token.colorPrimary}
            />
          </Suspense>
        </Card>
      )}
      {d?.topProducts && d.topCustomers && (
        <Row gutter={[16, 16]}>
          <Col xs={24} lg={12}>
            <TopTable
              id="top-products"
              title={t('dashboard.topProducts')}
              rows={d.topProducts}
              money={money}
              withQuantity
              to={hasPermission('reports.sales') ? `/app/reports/sales?groupBy=PRODUCT&from=${d.sales?.monthFrom}&to=${d.today}` : undefined}
            />
          </Col>
          <Col xs={24} lg={12}>
            <TopTable
              id="top-customers"
              title={t('dashboard.topCustomers')}
              rows={d.topCustomers}
              money={money}
              to={hasPermission('reports.sales') ? `/app/reports/sales?groupBy=CUSTOMER&from=${d.sales?.monthFrom}&to=${d.today}` : undefined}
            />
          </Col>
        </Row>
      )}
    </Flex>
  )
}

function Tiles({ d, money }: { d: Dashboard; money: (value: number) => string }) {
  const { t } = useTranslation()
  const { hasPermission } = useSession()
  const salesReport = hasPermission('reports.sales')
  const salesLink = (from: string, to: string) =>
    salesReport ? `/app/reports/sales?groupBy=DAY&from=${from}&to=${to}` : '/app/sales/invoices'
  const finance = hasPermission('reports.finance')
  const tiles: ReactNode[] = []

  if (d.sales) {
    const change = changeVersusLastYear(d.sales.month.ht, d.sales.sameMonthLastYear.ht)
    tiles.push(
      <Tile key="t" id="sales-today" title={t('dashboard.salesToday')} value={money(d.sales.today.ht)}
        extra={t('dashboard.invoices', { count: d.sales.today.documents })} to={salesLink(d.today, d.today)} />,
      <Tile key="m" id="sales-month" title={t('dashboard.salesMonth')} value={money(d.sales.month.ht)}
        extra={change === null ? t('dashboard.noComparison') : t('dashboard.versusLastYear', { change })}
        to={salesLink(d.sales.monthFrom, d.today)} />,
      <Tile key="y" id="sales-last-year" title={t('dashboard.salesLastYear')} value={money(d.sales.sameMonthLastYear.ht)}
        extra={t('dashboard.period', { from: formatDate(d.sales.lastYearFrom), to: formatDate(d.sales.lastYearTo) })}
        to={salesLink(d.sales.lastYearFrom, d.sales.lastYearTo)} />,
    )
  }
  if (d.margin) {
    tiles.push(
      <Tile key="mg" id="margin" title={t('dashboard.marginMonth')} value={money(d.margin.margin)}
        extra={d.margin.marginPct === null ? undefined : `${formatDecimal(d.margin.marginPct, 0, 2)} %`}
        to={`/app/reports/margins?from=${d.sales?.monthFrom ?? d.today.slice(0, 8) + '01'}&to=${d.today}`} />,
    )
  }
  if (d.cash) {
    tiles.push(
      <Tile key="c" id="cash" title={t('dashboard.cash')} value={money(d.cash.total)}
        extra={t('dashboard.cashBoxes', { count: d.cash.accounts })} to="/app/payments/cash" />,
    )
  }
  if (d.receivables) {
    tiles.push(
      <Tile key="r" id="receivables" title={t('dashboard.receivables')} value={money(d.receivables.total)}
        extra={t('dashboard.overdue', { amount: money(d.receivables.overdue) })}
        to={finance ? '/app/payments/receivables' : '/app/payments/statements'} />,
    )
  }
  if (d.payablesDue) {
    tiles.push(
      <Tile key="p" id="payables" title={t('dashboard.payablesDue')} value={money(d.payablesDue.amount)}
        extra={t('dashboard.invoices', { count: d.payablesDue.invoices })}
        to={finance ? '/app/payments/payables' : '/app/payments/disbursements'} />,
    )
  }
  if (d.instrumentsDue) {
    tiles.push(
      <Tile key="i" id="instruments" title={t('dashboard.instrumentsDue')} value={money(d.instrumentsDue.receivedAmount)}
        extra={t('dashboard.instrumentsDetail', {
          received: d.instrumentsDue.received,
          issued: d.instrumentsDue.issued,
          issuedAmount: money(d.instrumentsDue.issuedAmount),
        })}
        to="/app/payments/instruments" />,
    )
  }
  if (d.stock) {
    tiles.push(
      <Tile key="b" id="below-min" title={t('dashboard.belowMinimum')} value={formatQuantity(d.stock.belowMinimum)}
        to="/app/stock/levels?belowMin=1" />,
      <Tile key="e" id="expiring" title={t('dashboard.expiringLots')} value={formatQuantity(d.stock.expiringLots.lots)}
        extra={d.stock.expiringLots.firstExpiry === null ? undefined
          : t('dashboard.firstExpiry', { date: formatDate(d.stock.expiringLots.firstExpiry) })}
        to="/app/stock/levels" />,
    )
  }
  if (tiles.length === 0) {
    return <Typography.Paragraph type="secondary">{t('dashboard.noTiles')}</Typography.Paragraph>
  }
  return <Row gutter={[16, 16]}>{tiles}</Row>
}

function TopTable({ id, title, rows, money, withQuantity = false, to }: {
  id: string
  title: string
  rows: TopRow[]
  money: (value: number) => string
  withQuantity?: boolean
  to?: string
}) {
  const { t } = useTranslation()
  const arabic = currentLanguage() === 'ar'
  return (
    <Card size="small" title={title} extra={to === undefined ? undefined : <Link to={to}>{t('dashboard.openReport')}</Link>}>
      <div data-top={id}>
      <Table<TopRow>
        rowKey="id"
        size="small"
        pagination={false}
        dataSource={rows}
        locale={{ emptyText: t('dashboard.noSales') }}
        columns={[
          { key: 'code', title: t('fields.code'), dataIndex: 'code' },
          { key: 'name', title: t('dashboard.name'), render: (_v, r) => (arabic && r.labelAr ? r.labelAr : systemName('customer', r.label, r.code)) },
          ...(withQuantity
            ? [{ key: 'qty', title: t('reports.columns.quantity'), align: 'end' as const,
                render: (_v: unknown, r: TopRow) => `${formatQuantity(r.quantity)} ${unitCode(r.unit ?? '')}` }]
            : []),
          { key: 'ht', title: t('reports.columns.ht'), align: 'end', render: (_v, r) => money(r.ht) },
        ]}
      />
      </div>
    </Card>
  )
}
