/**
 * Paiements > Caisses (treasury.view or treasury.cash_session): one card per cash box of the user.
 *  - status (ouverte / fermée) and balance (= the cash in the box);
 *  - closed: « Ouvrir la caisse » (amount proposed = the balance);
 *  - open: the current session (opening amount, cash sales, movements, expected so far), « Dépense » (label +
 *    amount), « Versement en banque » (transfer to a BANK / CCP account), cancel a movement (reason, treasury.edit,
 *    only while its session is open), « Clôturer » (counted amount → the difference is shown BEFORE confirming);
 *  - past sessions with their report.
 */
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, App, Button, Card, Descriptions, Empty, Flex, Input, Modal, Select, Skeleton, Table, Tag, Typography } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSession } from '../auth/session'
import { DecimalInput } from '../components/DecimalInput'
import { formatDateTime } from '../format/date'
import { formatMoney } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import { useAccountOptions } from './accountOptions'
import { PAYMENTS_KEY, TREASURY_KEY, treasuryApi, useCashAccounts } from './api'
import { closingDifference, isCancellable } from './cashLogic'
import { OpenSessionModal } from './OpenSessionModal'
import { ReasonModal } from './ReasonModal'
import type { CashAccount, CashSession, Movement, SessionReport } from './types'
import { codeAndName } from '../i18n/systemLabels'

export default function CashBoxesPage() {
  const { t } = useTranslation()
  const { me } = useSession()
  const currency = me.currentCompany?.currency ?? 'DZD'
  const boxes = useCashAccounts()
  const [opening, setOpening] = useState<CashAccount | null>(null)

  return (
    <Flex vertical gap={16}>
      <Typography.Title level={3} style={{ margin: 0 }}>
        {t('payments.cash.title')}
      </Typography.Title>
      {boxes.error && <Alert type="error" showIcon title={errorMessage(t, boxes.error)} />}
      {boxes.isPending ? (
        <Skeleton active />
      ) : (boxes.data ?? []).length === 0 ? (
        <Empty description={t('payments.cash.none')} />
      ) : (
        (boxes.data ?? []).map((box) => <CashBoxCard key={box.id} box={box} currency={currency} onOpen={() => setOpening(box)} />)
      )}
      <OpenSessionModal key={opening?.id ?? 'none'} box={opening} currency={currency} onClose={() => setOpening(null)} />
    </Flex>
  )
}

function CashBoxCard({ box, currency, onOpen }: { box: CashAccount; currency: string; onOpen: () => void }) {
  const { t } = useTranslation()
  const { hasPermission } = useSession()
  const money = (v: number) => formatMoney(v, currency)
  const session = box.openSession
  const [history, setHistory] = useState(false)
  return (
    <Card
      size="small"
      data-testid={`cash-box-${box.code}`}
      title={
        <Flex gap={8} align="center" wrap>
          <span>{codeAndName('account', box)}</span>
          <Tag>{box.depotCode}</Tag>
          {session !== undefined ? <Tag color="green">{t('payments.cash.statusOpen')}</Tag> : <Tag color="red">{t('payments.cash.statusClosed')}</Tag>}
        </Flex>
      }
      extra={
        <Flex gap={8} align="center">
          <Typography.Text>
            {t('payments.cash.balance')}{t('common.colon')}<strong data-testid="box-balance">{money(box.balance)}</strong>
          </Typography.Text>
          {session === undefined && hasPermission('treasury.cash_session') && (
            <Button type="primary" onClick={onOpen}>
              {t('payments.cash.open')}
            </Button>
          )}
          <Button onClick={() => setHistory((h) => !h)}>{t('payments.cash.history')}</Button>
        </Flex>
      }
    >
      {session !== undefined ? (
        <SessionView sessionId={session.id} box={box} currency={currency} />
      ) : (
        <Typography.Text type="secondary">{t('payments.cash.closedText')}</Typography.Text>
      )}
      {history && <PastSessions box={box} currency={currency} />}
    </Card>
  )
}

/** The open session: summary, movements, expense / deposit / close. */
function SessionView({ sessionId, box, currency }: { sessionId: number; box: CashAccount; currency: string }) {
  const { t } = useTranslation()
  const { message } = App.useApp()
  const queryClient = useQueryClient()
  const { hasPermission } = useSession()
  const money = (v: number) => formatMoney(v, currency)
  const report = useQuery({
    queryKey: [...TREASURY_KEY, 'session', sessionId],
    queryFn: ({ signal }) => treasuryApi.session(sessionId, signal),
  })
  const [dialog, setDialog] = useState<'expense' | 'deposit' | 'close' | null>(null)
  const [cancelling, setCancelling] = useState<Movement | null>(null)
  const canEdit = hasPermission('treasury.edit')

  function refresh() {
    void queryClient.invalidateQueries({ queryKey: TREASURY_KEY })
    void queryClient.invalidateQueries({ queryKey: PAYMENTS_KEY })
  }

  if (report.isPending) return <Skeleton active />
  if (report.error) return <Alert type="error" showIcon title={errorMessage(t, report.error)} />
  const r = report.data
  return (
    <Flex vertical gap={12}>
      <SessionSummary report={r} currency={currency} />
      <Flex wrap gap={8}>
        {(hasPermission('treasury.cash_session') || canEdit) && <Button onClick={() => setDialog('expense')}>{t('payments.cash.expense')}</Button>}
        {canEdit && <Button onClick={() => setDialog('deposit')}>{t('payments.cash.deposit')}</Button>}
        {hasPermission('treasury.cash_session') && (
          <Button type="primary" danger onClick={() => setDialog('close')}>
            {t('payments.cash.close')}
          </Button>
        )}
      </Flex>
      <MovementsTable movements={r.movements} currency={currency} onCancel={canEdit ? setCancelling : undefined} />

      {dialog === 'expense' && (
        <ExpenseModal
          box={box}
          currency={currency}
          onClose={() => setDialog(null)}
          onDone={() => {
            refresh()
            void message.success(t('payments.cash.expenseSaved'))
          }}
        />
      )}
      {dialog === 'deposit' && (
        <DepositModal
          box={box}
          onClose={() => setDialog(null)}
          onDone={() => {
            refresh()
            void message.success(t('payments.cash.depositSaved'))
          }}
        />
      )}
      {dialog === 'close' && (
        <CloseModal
          session={r.session}
          currency={currency}
          onClose={() => setDialog(null)}
          onDone={(closed) => {
            refresh()
            void message.success(t('payments.cash.closed', { difference: money(closed.difference ?? 0) }))
          }}
        />
      )}
      <ReasonModal
        open={cancelling !== null}
        title={t('payments.cash.cancelMovementTitle')}
        okText={t('documents.actions.cancelConfirm')}
        text={cancelling === null ? undefined : t('payments.cash.cancelMovementText', { label: cancelling.label ?? '', amount: money(cancelling.amount) })}
        onConfirm={async (reason) => {
          try {
            await treasuryApi.cancelMovement((cancelling as Movement).id, reason)
            refresh()
            void message.success(t('payments.cash.movementCancelled'))
            return true
          } catch (error) {
            void message.error(errorMessage(t, error))
            return false
          }
        }}
        onClose={() => setCancelling(null)}
      />
    </Flex>
  )
}

export function SessionSummary({ report: r, currency }: { report: SessionReport; currency: string }) {
  const { t } = useTranslation()
  const money = (v: number) => formatMoney(v, currency)
  const s = r.session
  return (
    <Descriptions size="small" column={{ xs: 1, md: 3 }} bordered>
      <Descriptions.Item label={t('payments.cash.openedAt')}>{formatDateTime(s.openedAt)}</Descriptions.Item>
      <Descriptions.Item label={t('payments.cash.openingAmount')}>
        {money(s.openingAmount)}
        {s.openingAdjustment !== undefined && <Tag style={{ marginInlineStart: 8 }}>{t('payments.cash.adjustmentTag', { amount: money(s.openingAdjustment) })}</Tag>}
      </Descriptions.Item>
      <Descriptions.Item label={t('payments.cash.cashSales')}>
        <span data-testid="cash-sales">{t('payments.cash.cashSalesValue', { count: r.cashSales.count, total: money(r.cashSales.total) })}</span>
      </Descriptions.Item>
      {r.byKind.map((k) => (
        <Descriptions.Item key={k.kind} label={t(`payments.movementKinds.${k.kind}`)}>
          {`${k.count} · ${money(k.total)}`}
        </Descriptions.Item>
      ))}
      <Descriptions.Item label={t(s.status === 'OPEN' ? 'payments.cash.expectedSoFar' : 'payments.cash.expected')}>
        <strong data-testid="expected">{money(s.expectedAmount)}</strong>
      </Descriptions.Item>
      {s.countedAmount !== undefined && <Descriptions.Item label={t('payments.cash.counted')}>{money(s.countedAmount)}</Descriptions.Item>}
      {s.difference !== undefined && (
        <Descriptions.Item label={t('payments.cash.difference')}>
          <Typography.Text type={s.difference < 0 ? 'danger' : s.difference > 0 ? 'warning' : 'success'}>{money(s.difference)}</Typography.Text>
        </Descriptions.Item>
      )}
      {s.closedAt !== undefined && <Descriptions.Item label={t('payments.cash.closedAt')}>{formatDateTime(s.closedAt)}</Descriptions.Item>}
      {s.notes !== undefined && <Descriptions.Item label={t('fields.notes')}>{s.notes}</Descriptions.Item>}
    </Descriptions>
  )
}

export function MovementsTable({ movements, currency, onCancel }: { movements: Movement[]; currency: string; onCancel?: (m: Movement) => void }) {
  const { t } = useTranslation()
  return (
    <Table<Movement>
      rowKey="id"
      size="small"
      pagination={false}
      dataSource={movements}
      scroll={{ x: 'max-content' }}
      locale={{ emptyText: t('payments.cash.noMovement') }}
      rowClassName={(m) => (m.reversed ? 'row-archived' : '')}
      columns={[
        { key: 'date', title: t('payments.fields.date'), render: (_v, m) => formatDateTime(m.movementDate) },
        {
          key: 'kind',
          title: t('payments.cash.kind'),
          render: (_v, m) => (
            <>
              {t(`payments.movementKinds.${m.kind}`)}
              {m.adjustment !== undefined && <Tag style={{ marginInlineStart: 6 }}>{t(`payments.cash.adjustment.${m.adjustment}`)}</Tag>}
              {m.reversed && <Tag color="red">{t('payments.cash.reversed')}</Tag>}
              {m.reversalOfMovementId !== undefined && <Tag>{t('payments.cash.reversal')}</Tag>}
            </>
          ),
        },
        { key: 'label', title: t('payments.cash.label'), render: (_v, m) => m.label ?? m.paymentNumber ?? '' },
        {
          key: 'amount',
          title: t('payments.fields.amount'),
          align: 'end',
          render: (_v, m) => <Typography.Text type={m.amount < 0 ? 'danger' : undefined}>{formatMoney(m.amount, currency)}</Typography.Text>,
        },
        {
          key: 'action',
          render: (_v, m) =>
            onCancel !== undefined && isCancellable(m) ? (
              <Button size="small" type="link" danger onClick={() => onCancel(m)}>
                {t('payments.cash.cancelMovementTitle')}
              </Button>
            ) : null,
        },
      ]}
    />
  )
}

function ExpenseModal({ box, currency, onClose, onDone }: { box: CashAccount; currency: string; onClose: () => void; onDone: () => void }) {
  const { t } = useTranslation()
  const [label, setLabel] = useState('')
  const [amount, setAmount] = useState<number | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const valid = label.trim() !== '' && amount !== null && !Number.isNaN(amount) && amount > 0
  return (
    <Modal
      open
      title={t('payments.cash.expenseTitle', { box: box.code })}
      okText={t('common.save')}
      cancelText={t('common.cancel')}
      okButtonProps={{ disabled: !valid }}
      confirmLoading={busy}
      onCancel={onClose}
      onOk={async () => {
        setBusy(true)
        setError(null)
        try {
          await treasuryApi.record({ accountId: box.id, kind: 'EXPENSE', amount: amount as number, label: label.trim() })
          onDone()
          onClose()
        } catch (e) {
          setError(errorMessage(t, e))
        } finally {
          setBusy(false)
        }
      }}
      destroyOnHidden
    >
      <Flex vertical gap={8}>
        {error !== null && <Alert type="error" showIcon title={error} />}
        <label htmlFor="expense-label">{t('payments.cash.label')}</label>
        <Input id="expense-label" aria-label={t('payments.cash.label')} value={label} onChange={(e) => setLabel(e.target.value)} maxLength={500} autoFocus />
        <label htmlFor="expense-amount">{t('payments.fields.amount')}</label>
        <DecimalInput id="expense-amount" aria-label={t('payments.fields.amount')} value={amount} onChange={setAmount} suffix={currency === 'DZD' ? t('money.DZD') : currency} />
      </Flex>
    </Modal>
  )
}

function DepositModal({ box, onClose, onDone }: { box: CashAccount; onClose: () => void; onDone: () => void }) {
  const { t } = useTranslation()
  const accounts = useAccountOptions()
  const banks = accounts.options.filter((o) => o.kind === 'BANK' || o.kind === 'CCP')
  const [bankId, setBankId] = useState<number | undefined>(undefined)
  const [amount, setAmount] = useState<number | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const valid = bankId !== undefined && amount !== null && !Number.isNaN(amount) && amount > 0
  return (
    <Modal
      open
      title={t('payments.cash.depositTitle', { box: box.code })}
      okText={t('common.save')}
      cancelText={t('common.cancel')}
      okButtonProps={{ disabled: !valid }}
      confirmLoading={busy}
      onCancel={onClose}
      onOk={async () => {
        setBusy(true)
        setError(null)
        try {
          await treasuryApi.transfer({ fromAccountId: box.id, toAccountId: bankId as number, amount: amount as number, label: t('payments.cash.depositLabel') })
          onDone()
          onClose()
        } catch (e) {
          setError(errorMessage(t, e))
        } finally {
          setBusy(false)
        }
      }}
      destroyOnHidden
    >
      <Flex vertical gap={8}>
        {error !== null && <Alert type="error" showIcon title={error} />}
        <Select<number> aria-label={t('payments.instruments.bankAccount')} placeholder={t('payments.instruments.bankAccount')} value={bankId} onChange={setBankId} options={banks} />
        <DecimalInput aria-label={t('payments.fields.amount')} placeholder={t('payments.fields.amount')} value={amount} onChange={setAmount} />
      </Flex>
    </Modal>
  )
}

/** « Clôturer »: the counted cash; the difference with what is expected is shown before confirming. */
export function CloseModal({ session, currency, onClose, onDone }: { session: CashSession; currency: string; onClose: () => void; onDone: (s: CashSession) => void }) {
  const { t } = useTranslation()
  const [counted, setCounted] = useState<number | null>(null)
  const [notes, setNotes] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const difference = closingDifference(session.expectedAmount, counted)
  const money = (v: number) => formatMoney(v, currency)
  return (
    <Modal
      open
      title={t('payments.cash.closeTitle', { box: session.accountCode })}
      okText={t('payments.cash.closeConfirm')}
      okButtonProps={{ danger: true, disabled: difference === null || (counted ?? 0) < 0 }}
      cancelText={t('common.cancel')}
      confirmLoading={busy}
      onCancel={onClose}
      onOk={async () => {
        setBusy(true)
        setError(null)
        try {
          const closed = await treasuryApi.closeSession(session.id, counted as number, notes.trim() === '' ? null : notes.trim())
          onDone(closed)
          onClose()
        } catch (e) {
          setError(errorMessage(t, e))
        } finally {
          setBusy(false)
        }
      }}
      destroyOnHidden
    >
      <Flex vertical gap={8}>
        {error !== null && <Alert type="error" showIcon title={error} />}
        <Typography.Text>
          {t('payments.cash.expectedSoFar')}{t('common.colon')}<strong data-testid="close-expected">{money(session.expectedAmount)}</strong>
        </Typography.Text>
        <label htmlFor="counted-amount">{t('payments.cash.counted')}</label>
        <DecimalInput id="counted-amount" aria-label={t('payments.cash.counted')} value={counted} onChange={setCounted} autoFocus />
        {difference !== null && (
          <Alert
            data-testid="close-difference"
            type={difference === 0 ? 'success' : 'warning'}
            showIcon
            title={difference === 0 ? t('payments.cash.noDifference') : t('payments.cash.differenceText', { amount: money(difference) })}
          />
        )}
        <Input.TextArea aria-label={t('fields.notes')} placeholder={t('fields.notes')} value={notes} onChange={(e) => setNotes(e.target.value)} autoSize={{ minRows: 1, maxRows: 3 }} />
      </Flex>
    </Modal>
  )
}

function PastSessions({ box, currency }: { box: CashAccount; currency: string }) {
  const { t } = useTranslation()
  const money = (v: number | undefined) => (v === undefined ? '' : formatMoney(v, currency))
  const [shown, setShown] = useState<number | null>(null)
  const list = useQuery({
    queryKey: [...TREASURY_KEY, 'sessions', box.id],
    queryFn: ({ signal }) => treasuryApi.sessions(box.id, 'status=CLOSED&page=0&size=20', signal),
  })
  const report = useQuery({
    queryKey: [...TREASURY_KEY, 'session', shown],
    queryFn: ({ signal }) => treasuryApi.session(shown as number, signal),
    enabled: shown !== null,
  })
  return (
    <Flex vertical gap={8} style={{ marginTop: 12 }}>
      <Typography.Text strong>{t('payments.cash.pastSessions')}</Typography.Text>
      <Table<CashSession>
        rowKey="id"
        size="small"
        loading={list.isFetching}
        pagination={false}
        dataSource={list.data?.items ?? []}
        onRow={(s) => ({ onClick: () => setShown(s.id), style: { cursor: 'pointer' } })}
        columns={[
          { key: 'openedAt', title: t('payments.cash.openedAt'), render: (_v, s) => formatDateTime(s.openedAt) },
          { key: 'closedAt', title: t('payments.cash.closedAt'), render: (_v, s) => formatDateTime(s.closedAt) },
          { key: 'opening', title: t('payments.cash.openingAmount'), align: 'end', render: (_v, s) => money(s.openingAmount) },
          { key: 'expected', title: t('payments.cash.expected'), align: 'end', render: (_v, s) => money(s.expectedAmount) },
          { key: 'counted', title: t('payments.cash.counted'), align: 'end', render: (_v, s) => money(s.countedAmount) },
          {
            key: 'difference',
            title: t('payments.cash.difference'),
            align: 'end',
            render: (_v, s) => <Typography.Text type={(s.difference ?? 0) < 0 ? 'danger' : undefined}>{money(s.difference)}</Typography.Text>,
          },
        ]}
      />
      <Modal open={shown !== null} title={t('payments.cash.report')} footer={null} onCancel={() => setShown(null)} width={900} destroyOnHidden>
        {report.data === undefined ? (
          <Skeleton active />
        ) : (
          <Flex vertical gap={12}>
            <SessionSummary report={report.data} currency={currency} />
            <MovementsTable movements={report.data.movements} currency={currency} />
          </Flex>
        )}
      </Modal>
    </Flex>
  )
}
