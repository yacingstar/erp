/**
 * Rapports > Export comptable (reports.accounting_export): the files for the accountant, one Excel sheet each.
 * A month (default: the current one): journal des ventes, journal des achats, journal des encaissements /
 * décaissements, état de TVA (also shown here); a year: état clients annuel. Headers in the user's language.
 */
import { useQuery } from '@tanstack/react-query'
import { Alert, Button, Card, Col, DatePicker, Flex, Row, Select, Table, Typography } from 'antd'
import dayjs from 'dayjs'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSession } from '../auth/session'
import { formatMoney, formatRate } from '../format/number'
import { currentLanguage } from '../i18n'
import { errorMessage } from '../i18n/errorMessage'
import { accountingUrl, REPORTS_KEY, reportsApi } from './api'
import type { VatRate } from './types'

export default function AccountingExportPage() {
  const { t } = useTranslation()
  const { me } = useSession()
  const language = currentLanguage()
  const currency = me.currentCompany?.currency ?? 'DZD'
  const money = (value: number) => formatMoney(value, currency)
  const [month, setMonth] = useState(dayjs().format('YYYY-MM'))
  const [year, setYear] = useState(dayjs().year())
  const [direction, setDirection] = useState<string>('')
  const vat = useQuery({
    queryKey: [...REPORTS_KEY, 'vat', month],
    queryFn: ({ signal }) => reportsApi.vat(month, signal),
  })

  const monthFiles = [
    { id: 'sales-journal', labelKey: 'reports.accounting.salesJournal', helpKey: 'reports.accounting.salesJournalHelp' },
    { id: 'purchase-journal', labelKey: 'reports.accounting.purchaseJournal', helpKey: 'reports.accounting.purchaseJournalHelp' },
    { id: 'vat', labelKey: 'reports.accounting.vat', helpKey: 'reports.accounting.vatHelp' },
  ] as const

  return (
    <Flex vertical gap={16}>
      <Typography.Title level={3} style={{ margin: 0 }}>
        {t('reports.accounting.title')}
      </Typography.Title>
      <Typography.Text type="secondary">{t('reports.accounting.intro')}</Typography.Text>
      <Row gutter={[16, 16]}>
        <Col xs={24} lg={14}>
          <Card size="small" title={t('reports.accounting.monthFiles')}>
            <Flex vertical gap={12}>
              <Flex gap={8} align="center">
                <Typography.Text>{t('reports.accounting.month')}</Typography.Text>
                <DatePicker
                  picker="month"
                  aria-label={t('reports.accounting.month')}
                  allowClear={false}
                  format="MM/YYYY"
                  value={dayjs(`${month}-01`)}
                  onChange={(value) => value && setMonth(value.format('YYYY-MM'))}
                />
              </Flex>
              {monthFiles.map((file) => (
                <Flex key={file.id} gap={12} align="center" wrap>
                  <Button href={accountingUrl(file.id, { month, lang: language })} data-export={file.id} style={{ minWidth: 230 }}>
                    {t(file.labelKey)}
                  </Button>
                  <Typography.Text type="secondary">{t(file.helpKey)}</Typography.Text>
                </Flex>
              ))}
              <Flex gap={12} align="center" wrap>
                <Button href={accountingUrl('payments-journal', { month, direction, lang: language })} data-export="payments-journal"
                  style={{ minWidth: 230 }}>
                  {t('reports.accounting.paymentsJournal')}
                </Button>
                <Select
                  style={{ width: 200 }}
                  aria-label={t('reports.accounting.direction')}
                  value={direction}
                  onChange={setDirection}
                  options={[
                    { value: '', label: t('reports.accounting.bothDirections') },
                    { value: 'IN', label: t('reports.accounting.receiptsOnly') },
                    { value: 'OUT', label: t('reports.accounting.disbursementsOnly') },
                  ]}
                />
              </Flex>
            </Flex>
          </Card>
        </Col>
        <Col xs={24} lg={10}>
          <Card size="small" title={t('reports.accounting.yearFiles')}>
            <Flex vertical gap={12}>
              <Flex gap={8} align="center">
                <Typography.Text>{t('reports.accounting.year')}</Typography.Text>
                <DatePicker
                  picker="year"
                  aria-label={t('reports.accounting.year')}
                  allowClear={false}
                  value={dayjs(`${year}-01-01`)}
                  onChange={(value) => value && setYear(value.year())}
                />
              </Flex>
              <Flex gap={12} align="center" wrap>
                <Button href={accountingUrl('customers-annual', { year, lang: language })} data-export="customers-annual">
                  {t('reports.accounting.customersAnnual')}
                </Button>
                <Typography.Text type="secondary">{t('reports.accounting.customersAnnualHelp')}</Typography.Text>
              </Flex>
            </Flex>
          </Card>
        </Col>
      </Row>

      <Card size="small" title={t('reports.accounting.vatTitle', { month: dayjs(`${month}-01`).format('MM/YYYY') })}>
        {vat.error && <Alert type="error" showIcon title={errorMessage(t, vat.error)} />}
        {vat.data && !vat.data.applies && <Alert type="info" showIcon title={t('reports.accounting.ifu')} data-vat="ifu" />}
        {vat.data?.applies && (
          <Flex vertical gap={12}>
            <Table<VatRate>
              rowKey="ratePct"
              size="small"
              pagination={false}
              dataSource={vat.data.rates}
              locale={{ emptyText: t('reports.empty') }}
              columns={[
                { key: 'rate', title: t('reports.accounting.rate'), render: (_v, r) => `${formatRate(r.ratePct)} %` },
                { key: 'salesBase', title: t('reports.accounting.salesBase'), align: 'end', render: (_v, r) => money(r.salesBase) },
                { key: 'collected', title: t('reports.accounting.collected'), align: 'end', render: (_v, r) => money(r.collected) },
                { key: 'purchasesBase', title: t('reports.accounting.purchasesBase'), align: 'end', render: (_v, r) => money(r.purchasesBase) },
                { key: 'deductible', title: t('reports.accounting.deductible'), align: 'end', render: (_v, r) => money(r.deductible) },
                { key: 'balance', title: t('reports.accounting.balance'), align: 'end', render: (_v, r) => money(r.balance) },
              ]}
            />
            <Typography.Text strong data-vat="net">
              {vat.data.net >= 0
                ? t('reports.accounting.netToPay', { amount: money(vat.data.net) })
                : t('reports.accounting.vatCredit', { amount: money(-vat.data.net) })}
            </Typography.Text>
            <Typography.Text type="secondary">{t('reports.accounting.stampCollected', { amount: money(vat.data.stampDuty) })}</Typography.Text>
          </Flex>
        )}
      </Card>
    </Flex>
  )
}
