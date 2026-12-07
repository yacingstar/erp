/**
 * Paiements > Relevés (payments.view): the statement of a customer or a supplier for a date range (empty = from the
 * beginning / up to now): opening balance, one line per invoice / credit note / payment / bounce / cancellation with
 * the running balance, totals, closing balance; PDF in FR / AR / bilingual. URL `?partnerType=CUSTOMER&partnerId=12`
 * (the "Relevé" buttons of the customer / supplier forms and of the aging tables open it).
 */
import { useQuery } from '@tanstack/react-query'
import { Alert, Button, DatePicker, Dropdown, Empty, Flex, Segmented, Space, Table, Tag, Typography } from 'antd'
import dayjs from 'dayjs'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSearchParams } from 'react-router'
import { useSession } from '../auth/session'
import { CustomerSelect, SupplierSelect } from '../documents/fields'
import { openInNewTab, PRINT_LANGUAGES, type PrintLanguage } from '../documents/print'
import { formatDate } from '../format/date'
import { formatMoney } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import { useSalesSettings } from '../sales/api'
import { PAYMENTS_KEY, statementsApi } from './api'
import { rangeQuery, statementPdfUrl } from './paymentLogic'
import type { PartnerType, StatementLine } from './types'


const KIND_COLORS: Record<string, string> = { BOUNCE: 'red', CANCELLATION: 'orange', CREDIT_NOTE: 'purple', PAYMENT: 'green' }

export default function StatementPage() {
  const { t } = useTranslation()
  const { me } = useSession()
  const settings = useSalesSettings()
  const [params, setParams] = useSearchParams()
  const partnerType: PartnerType = params.get('partnerType') === 'SUPPLIER' ? 'SUPPLIER' : 'CUSTOMER'
  const partnerId = Number(params.get('partnerId')) || undefined
  const [range, setRange] = useState<[string | null, string | null]>([null, null])
  const currency = me.currentCompany?.currency ?? 'DZD'
  const money = (v: number | undefined) => (v === undefined ? '' : formatMoney(v, currency))

  const query = rangeQuery(range[0], range[1])
  const statement = useQuery({
    queryKey: [...PAYMENTS_KEY, 'statement', partnerType, partnerId, query],
    queryFn: ({ signal }) => statementsApi.statement(partnerType, partnerId as number, query, signal),
    enabled: partnerId !== undefined,
  })
  const s = statement.data

  function choose(type: PartnerType, id: number | undefined) {
    const next = new URLSearchParams({ partnerType: type })
    if (id !== undefined) next.set('partnerId', String(id))
    setParams(next, { replace: true })
  }

  const defaultLanguage = settings.data?.documentLanguage ?? 'FR'
  const print = (language: PrintLanguage) => {
    if (partnerId !== undefined) openInNewTab(statementPdfUrl(partnerType, partnerId, language, range[0], range[1]))
  }

  return (
    <Flex vertical gap={16}>
      <Typography.Title level={3} style={{ margin: 0 }}>
        {t('payments.statement.title')}
      </Typography.Title>
      <Flex wrap gap={12} align="center">
        <Segmented<PartnerType>
          aria-label={t('payments.statement.partnerType')}
          value={partnerType}
          onChange={(type) => choose(type, undefined)}
          options={[
            { value: 'CUSTOMER', label: t('payments.statement.customer') },
            { value: 'SUPPLIER', label: t('payments.statement.supplier') },
          ]}
        />
        <div style={{ width: 280 }}>
          {partnerType === 'CUSTOMER' ? (
            <CustomerSelect aria-label={t('documents.fields.customer')} value={partnerId} currentLabel={s?.partnerName} onChange={(id) => choose('CUSTOMER', id)} />
          ) : (
            <SupplierSelect value={partnerId} currentLabel={s?.partnerName} onChange={(id) => choose('SUPPLIER', id)} />
          )}
        </div>
        <DatePicker.RangePicker
          aria-label={t('documents.list.dates')}
          value={[range[0] ? dayjs(range[0]) : null, range[1] ? dayjs(range[1]) : null]}
          allowEmpty={[true, true]}
          format="DD/MM/YYYY"
          onChange={(dates) => setRange([dates?.[0]?.format('YYYY-MM-DD') ?? null, dates?.[1]?.format('YYYY-MM-DD') ?? null])}
        />
        <Space.Compact>
          <Button disabled={partnerId === undefined} onClick={() => print(defaultLanguage)}>
            {t('print.print', { language: t(`print.languages.${defaultLanguage}`) })}
          </Button>
          <Dropdown
            disabled={partnerId === undefined}
            trigger={['click']}
            menu={{ items: PRINT_LANGUAGES.map((l) => ({ key: l, label: t(`print.languages.${l}`) })), onClick: ({ key }) => print(key as PrintLanguage) }}
          >
            <Button disabled={partnerId === undefined} aria-label={t('print.more')}>
              ▾
            </Button>
          </Dropdown>
        </Space.Compact>
      </Flex>

      {partnerId === undefined ? (
        <Empty description={t('payments.statement.choose')} />
      ) : statement.error ? (
        <Alert type="error" showIcon title={errorMessage(t, statement.error)} />
      ) : (
        <>
          <Flex wrap gap={24}>
            <Typography.Text>
              {t('payments.statement.opening')}{t('common.colon')}<strong data-testid="statement-opening">{money(s?.openingBalance)}</strong>
            </Typography.Text>
            <Typography.Text>
              {t('payments.statement.closing')}{t('common.colon')}<strong data-testid="statement-closing">{money(s?.closingBalance)}</strong>
            </Typography.Text>
          </Flex>
          <Table<StatementLine>
            rowKey={(l) => `${l.kind}-${l.documentId}-${l.date}`}
            size="small"
            loading={statement.isFetching}
            pagination={false}
            dataSource={s?.lines ?? []}
            scroll={{ x: 'max-content' }}
            locale={{ emptyText: t('payments.statement.noLine') }}
            columns={[
              { key: 'date', title: t('payments.fields.date'), render: (_v, l) => formatDate(l.date) },
              { key: 'kind', title: t('payments.statement.kind'), render: (_v, l) => <Tag color={KIND_COLORS[l.kind]}>{t(`payments.statement.kinds.${l.kind}`)}</Tag> },
              { key: 'number', title: t('documents.fields.number'), dataIndex: 'number' },
              {
                key: 'reference',
                title: t('payments.statement.reference'),
                render: (_v, l) => [l.method === undefined ? null : t(`payments.methods.${l.method}`), l.reference].filter(Boolean).join(' · '),
              },
              { key: 'debit', title: t('payments.statement.debit'), align: 'end', render: (_v, l) => money(l.debit) },
              { key: 'credit', title: t('payments.statement.credit'), align: 'end', render: (_v, l) => money(l.credit) },
              { key: 'balance', title: t('payments.statement.balance'), align: 'end', render: (_v, l) => <strong>{money(l.balance)}</strong> },
            ]}
            summary={() =>
              s === undefined ? null : (
                <Table.Summary.Row>
                  <Table.Summary.Cell index={0} colSpan={4}>
                    <strong>{t('payments.statement.totals')}</strong>
                  </Table.Summary.Cell>
                  <Table.Summary.Cell index={4} align="end">
                    {money(s.totalDebit)}
                  </Table.Summary.Cell>
                  <Table.Summary.Cell index={5} align="end">
                    {money(s.totalCredit)}
                  </Table.Summary.Cell>
                  <Table.Summary.Cell index={6} align="end">
                    <strong>{money(s.closingBalance)}</strong>
                  </Table.Summary.Cell>
                </Table.Summary.Row>
              )
            }
          />
        </>
      )}
    </Flex>
  )
}
