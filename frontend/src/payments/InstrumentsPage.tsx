/**
 * Paiements > Portefeuille chèques & traites (payments.view): tabs En portefeuille / Remis en banque / Encaissés /
 * Impayés / Échéances proches (due within 10 days, still in hand or deposited). Multi-select actions with a
 * confirmation: « Remettre en banque » (choose the BANK / CCP account; one deposit for all, all or nothing),
 * « Encaissé » (the money reached the bank), « Impayé » (reason: the payment stops counting, the debt comes back).
 */
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, App, Button, Flex, Modal, Select, Table, Tabs, Typography, type TableColumnsType } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useNavigate } from 'react-router'
import { useSession } from '../auth/session'
import { formatDate } from '../format/date'
import { formatMoney } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import { PAYMENTS_KEY, paymentPath, paymentsApi, TREASURY_KEY } from './api'
import { useAccountOptions } from './accountOptions'
import { InstrumentStatusTag } from './InstrumentStatusTag'
import { DUE_SOON_DAYS, portfolioQuery, type PortfolioTab } from './paymentLogic'
import { ReasonModal } from './ReasonModal'
import type { InstrumentItem, InstrumentStatus } from './types'
import { systemName } from '../i18n/systemLabels'


const TABS: PortfolioTab[] = ['IN_HAND', 'DEPOSITED', 'CLEARED', 'BOUNCED', 'DUE_SOON']

export default function InstrumentsPage() {
  const { t } = useTranslation()
  const { message } = App.useApp()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const { me, hasPermission } = useSession()
  const currency = me.currentCompany?.currency ?? 'DZD'
  const [tab, setTab] = useState<PortfolioTab>('IN_HAND')
  const [selected, setSelected] = useState<number[]>([])
  const [action, setAction] = useState<'deposit' | 'clear' | 'bounce' | null>(null)
  const [bankId, setBankId] = useState<number | undefined>(undefined)
  const [busy, setBusy] = useState(false)
  const [alert, setAlert] = useState<string | null>(null)
  const accounts = useAccountOptions()
  const banks = accounts.options.filter((o) => o.kind === 'BANK' || o.kind === 'CCP')

  const query = portfolioQuery(tab)
  const list = useQuery({
    queryKey: [...PAYMENTS_KEY, 'instruments', query],
    queryFn: ({ signal }) => paymentsApi.instruments(query, signal),
    placeholderData: keepPreviousData,
  })
  const rows = list.data?.items ?? []
  const chosen = rows.filter((r) => selected.includes(r.id))
  const total = chosen.reduce((sum, r) => sum + Math.round(r.amount * 100), 0) / 100
  const statuses = new Set(chosen.map((r) => r.instrumentStatus))
  const only = (status: InstrumentStatus) => chosen.length > 0 && statuses.size === 1 && statuses.has(status)
  const receivedOnly = chosen.every((r) => r.direction === 'IN')
  const canDeposit = hasPermission('payments.receive') && only('IN_HAND') && receivedOnly
  const canClear =
    chosen.length > 0 &&
    chosen.every((r) => r.instrumentStatus === 'DEPOSITED' || (r.direction === 'OUT' && r.instrumentStatus === 'IN_HAND')) &&
    chosen.every((r) => hasPermission(r.direction === 'IN' ? 'payments.receive' : 'payments.pay'))
  const canBounce = hasPermission('payments.cancel') && chosen.length > 0 && chosen.every((r) => r.instrumentStatus !== 'BOUNCED')

  function done(text: string) {
    setSelected([])
    setAction(null)
    void message.success(text)
    void queryClient.invalidateQueries({ queryKey: PAYMENTS_KEY })
    void queryClient.invalidateQueries({ queryKey: TREASURY_KEY })
    void queryClient.invalidateQueries({ queryKey: ['sales'] })
  }

  async function deposit() {
    if (bankId === undefined) return
    setBusy(true)
    setAlert(null)
    try {
      await paymentsApi.deposit(chosen.map((r) => r.id), bankId)
      done(t('payments.instruments.deposited', { count: chosen.length }))
    } catch (error) {
      setAlert(errorMessage(t, error))
      setAction(null)
    } finally {
      setBusy(false)
    }
  }

  /** clear / bounce one by one (the API has one call per payment); stops at the first refusal */
  async function eachOne(call: (row: InstrumentItem) => Promise<unknown>, text: string): Promise<boolean> {
    setBusy(true)
    setAlert(null)
    let ok = 0
    try {
      for (const row of chosen) {
        await call(row)
        ok += 1
      }
      done(t(text, { count: ok }))
      return true
    } catch (error) {
      setAlert(`${errorMessage(t, error)}${ok > 0 ? ` ${t('payments.instruments.partlyDone', { count: ok })}` : ''}`)
      void queryClient.invalidateQueries({ queryKey: PAYMENTS_KEY })
      setSelected([])
      return false
    } finally {
      setBusy(false)
    }
  }

  const columns: TableColumnsType<InstrumentItem> = [
    { key: 'due', title: t('payments.fields.instrumentDueDate'), render: (_v, r) => formatDate(r.instrumentDueDate) },
    { key: 'method', title: t('payments.fields.method'), render: (_v, r) => t(`payments.methods.${r.method}`) },
    { key: 'instrumentNumber', title: t('payments.fields.instrumentNumber'), dataIndex: 'instrumentNumber' },
    { key: 'bank', title: t('payments.fields.instrumentBank'), dataIndex: 'instrumentBank' },
    { key: 'partner', title: t('payments.fields.partner'), render: (_v, r) => `${systemName('customer', r.partnerName)}${r.direction === 'OUT' ? ` (${t('payments.instruments.paid')})` : ''}` },
    { key: 'drawer', title: t('payments.fields.drawerName'), dataIndex: 'drawerName' },
    { key: 'number', title: t('documents.fields.number'), dataIndex: 'number' },
    { key: 'status', title: t('common.status'), render: (_v, r) => <InstrumentStatusTag status={r.instrumentStatus} /> },
    { key: 'amount', title: t('payments.fields.amount'), align: 'end', render: (_v, r) => formatMoney(r.amount, currency) },
  ]

  return (
    <Flex vertical gap={16}>
      <Typography.Title level={3} style={{ margin: 0 }}>
        {t('payments.instruments.title')}
      </Typography.Title>
      <Tabs
        activeKey={tab}
        onChange={(key) => {
          setTab(key as PortfolioTab)
          setSelected([])
        }}
        items={TABS.map((key) => ({ key, label: t(`payments.instruments.tabs.${key}`, { days: DUE_SOON_DAYS }) }))}
      />
      {alert !== null && <Alert type="error" showIcon title={alert} closable onClose={() => setAlert(null)} />}
      {list.error && <Alert type="error" showIcon title={errorMessage(t, list.error)} />}
      <Flex wrap gap={8} align="center">
        <Typography.Text data-testid="selection">
          {t('payments.instruments.selection', { count: chosen.length, total: formatMoney(total, currency) })}
        </Typography.Text>
        <Button type="primary" disabled={!canDeposit} onClick={() => setAction('deposit')}>
          {t('payments.instruments.deposit')}
        </Button>
        <Button disabled={!canClear} onClick={() => setAction('clear')}>
          {t('payments.instruments.clear')}
        </Button>
        <Button danger disabled={!canBounce} onClick={() => setAction('bounce')}>
          {t('payments.instruments.bounce')}
        </Button>
      </Flex>
      <Table<InstrumentItem>
        rowKey="id"
        size="middle"
        columns={columns}
        dataSource={rows}
        loading={list.isFetching}
        pagination={false}
        scroll={{ x: 'max-content' }}
        rowSelection={{ selectedRowKeys: selected, onChange: (keys) => setSelected(keys as number[]) }}
        onRow={(row) => ({ onDoubleClick: () => void navigate(paymentPath(row.direction, row.id)) })}
        locale={{ emptyText: t('list.empty') }}
      />

      <Modal
        open={action === 'deposit'}
        title={t('payments.instruments.depositTitle')}
        okText={t('payments.instruments.deposit')}
        okButtonProps={{ disabled: bankId === undefined }}
        cancelText={t('common.cancel')}
        confirmLoading={busy}
        onOk={() => void deposit()}
        onCancel={() => setAction(null)}
        destroyOnHidden
      >
        <Flex vertical gap={12}>
          <Typography.Text>{t('payments.instruments.depositText', { count: chosen.length, total: formatMoney(total, currency) })}</Typography.Text>
          <Select<number>
            aria-label={t('payments.instruments.bankAccount')}
            placeholder={t('payments.instruments.bankAccount')}
            value={bankId}
            onChange={setBankId}
            options={banks}
            notFoundContent={t('payments.fields.noAccount')}
          />
        </Flex>
      </Modal>
      <Modal
        open={action === 'clear'}
        title={t('payments.instruments.clearTitle')}
        okText={t('payments.instruments.clear')}
        cancelText={t('common.cancel')}
        confirmLoading={busy}
        onOk={() => void eachOne((r) => paymentsApi.clear(r.id), 'payments.instruments.cleared')}
        onCancel={() => setAction(null)}
        destroyOnHidden
      >
        {t('payments.instruments.clearText', { count: chosen.length, total: formatMoney(total, currency) })}
      </Modal>
      <ReasonModal
        open={action === 'bounce'}
        title={t('payments.instruments.bounceTitle')}
        okText={t('payments.instruments.bounce')}
        text={t('payments.instruments.bounceText', { count: chosen.length, total: formatMoney(total, currency) })}
        reasonLabel={t('payments.instruments.bounceReason')}
        onConfirm={(reason) => eachOne((r) => paymentsApi.bounce(r.id, reason), 'payments.instruments.bounced')}
        onClose={() => setAction(null)}
      />
    </Flex>
  )
}
