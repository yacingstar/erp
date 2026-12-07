/**
 * Ventes > Vente comptoir (permission sales.counter): a FULL-SCREEN page (no side menu) built for speed.
 *
 *  - the big "Scanner / code" field always has the focus: Enter adds the product (or +1 on its line);
 *  - lines: designation, quantity with − / +, price, total, delete;
 *  - customer: "Client comptoir" by default (F2 to choose another one, shown in orange with its credit position);
 *  - payment method: Espèces by default (F4 = next method); amount received + change to give back when CASH;
 *  - depot: the user's depot (several: chosen once, remembered in localStorage);
 *  - F9 "Encaisser": POST /api/sales/counter (draft + validation in one step) → invoice number + change to give,
 *    the 80 mm ticket opens in a new tab, the screen is ready for the next sale. Same confirmations as the editor
 *    (below cost, credit limit of a chosen customer); stock problems on the line row. Esc: empty the sale (asks).
 *
 * Payment (prompt 21): the sale records its payment at once (server side, report 20):
 *  - Espèces: needs the OPEN cash session of the depot's cash box. The screen shows the session state; closed = a
 *    clear banner and « Ouvrir la caisse » (treasury.cash_session) instead of the Encaisser button (NO_OPEN_CASH_SESSION
 *    from the server shows the same banner); after each sale the session's expected cash is refreshed;
 *  - Chèque: number, bank and due date required (drawer optional); Carte / Virement: the bank account to choose when
 *    there are several (GET /treasury/counter-bank-accounts, readable with sales.counter); À terme: only for a chosen
 *    customer, never Client comptoir.
 */
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, App, Button, Card, Col, DatePicker, Flex, Input, Layout, Modal, Result, Row, Segmented, Select, Table, Tag, Typography, theme } from 'antd'
import dayjs from 'dayjs'
import { useEffect, useEffectEvent, useRef, useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import { api, type ApiError } from '../api/client'
import { useSession } from '../auth/session'
import { DecimalInput } from '../components/DecimalInput'
import { LanguageSwitch } from '../components/LanguageSwitch'
import type { Page } from '../crud/listQuery'
import { mapDocumentError, NO_ERRORS, type DocumentErrors } from '../documents/documentErrors'
import { previewTotals } from '../documents/editorLines'
import { CustomerSelect } from '../documents/fields'
import { ScanField, type ScanFieldHandle } from '../documents/ScanField'
import type { EditorLine } from '../documents/types'
import { formatMoney, formatPrice, formatQuantity } from '../format/number'
import type { PartnerListItem, PriceGrid } from '../masterdata/types'
import { CASH_ACCOUNTS_KEY, useCashAccounts, useCounterBankAccounts } from '../payments/api'
import { OpenSessionModal } from '../payments/OpenSessionModal'
import type { CashAccount } from '../payments/types'
import { useSalesSettings, salesApi } from './api'
import { addToCounter, changeToGive, counterDepotKey, levelPriceOf, safeStorage, stepQuantity, ticketUrl } from './counterLogic'
import { EXPOSURE_KEY, useExposure } from './exposure'
import { ExposureView } from './ExposurePanel'
import { isConfirmationError, sendWithConfirmations, useSaleConfirmations } from './SaleConfirmations'
import { counterMethods, missingChequeFields, type ChequeFields } from './counterPayment'
import { taxFlags } from './salesDocument'
import type { PaymentMethod, SalesConfirmations, SalesDetail } from './types'
import { codeAndName, systemName } from '../i18n/systemLabels'

interface LastSale {
  id: number
  number: string
  totalTtc: number
  paymentMethod: PaymentMethod
  change: number | null
  /** false = the browser blocked the new tab: a button opens the ticket */
  ticketOpened: boolean
}

/** The COMPTOIR customer of the company (code COMPTOIR, created by the onboarding). */
function useCounterCustomer() {
  return useQuery({
    queryKey: ['masterdata', 'customers', 'comptoir'],
    queryFn: async ({ signal }) => {
      const page = await api.get<Page<PartnerListItem>>('/masterdata/customers?q=COMPTOIR&status=active&page=0&size=20', { signal })
      return page.items.find((c) => c.code === 'COMPTOIR') ?? null
    },
    staleTime: 5 * 60_000,
  })
}

export default function CounterPage() {
  const { t } = useTranslation()
  const { token } = theme.useToken()
  const { message, modal } = App.useApp()
  const queryClient = useQueryClient()
  const { me, hasPermission } = useSession()
  const settings = useSalesSettings()
  const comptoir = useCounterCustomer()
  const scan = useRef<ScanFieldHandle>(null)
  const intercepted = useRef<ApiError | null>(null)

  const [lines, setLines] = useState<EditorLine[]>([])
  const [chosenCustomerId, setChosenCustomerId] = useState<number | null>(null)
  const [chosenMethod, setPaymentMethod] = useState<PaymentMethod>('CASH')
  const [cheque, setCheque] = useState<ChequeFields>({ number: '', bank: '', dueDate: null, drawer: '' })
  const [chequeChecked, setChequeChecked] = useState(false)
  const [bankAccountId, setBankAccountId] = useState<number | undefined>(undefined)
  const [openingBox, setOpeningBox] = useState<CashAccount | null>(null)
  const [given, setGiven] = useState<number | null>(null)
  const [errors, setErrors] = useState<DocumentErrors>(NO_ERRORS)
  const [busy, setBusy] = useState(false)
  const [lastSale, setLastSale] = useState<LastSale | null>(null)
  const [pickingCustomer, setPickingCustomer] = useState(false)
  const [asking, setAsking] = useState(false)

  // ---------- depot: the user's one, or the one chosen once (remembered) ----------
  const storageKey = counterDepotKey(me.currentCompany?.id)
  const [depotId, setDepotId] = useState<number | undefined>(() => {
    if (me.depots.length === 1) return me.depots[0].id
    const stored = Number(safeStorage.get(storageKey))
    return me.depots.some((d) => d.id === stored) ? stored : undefined
  })
  const depot = me.depots.find((d) => d.id === depotId)
  function chooseDepot(id: number) {
    setDepotId(id)
    safeStorage.set(storageKey, String(id))
  }

  // ---------- customer ----------
  const customerId = chosenCustomerId ?? comptoir.data?.id ?? null
  const exposure = useExposure(customerId)
  const priceLevelId = exposure.data?.priceLevelId
  const isComptoir = chosenCustomerId === null
  // À terme only for a chosen customer (Client comptoir pays now)
  const methods = counterMethods(isComptoir)
  const paymentMethod: PaymentMethod = methods.includes(chosenMethod) ? chosenMethod : 'CASH'

  // ---------- cash session of the depot's cash box ----------
  const canOpenSession = hasPermission('treasury.cash_session')
  const cashBoxes = useCashAccounts(hasPermission('treasury.view') || canOpenSession)
  const depotBoxes = (cashBoxes.data ?? []).filter((b) => b.depotId === depotId)
  const openBox = depotBoxes.find((b) => b.openSession !== undefined)
  const sessionClosed = cashBoxes.data !== undefined && openBox === undefined
  const [serverSaysClosed, setServerSaysClosed] = useState(false)
  const cashBlocked = sessionClosed || (serverSaysClosed && openBox === undefined)
  // CARD / TRANSFER: the active BANK / CCP accounts (sales.counter endpoint: a cashier can read them too)
  const bankOptions = (useCounterBankAccounts().data ?? []).map((a) => ({ value: a.id, label: codeAndName('account', a) }))
  const canOverridePrice = hasPermission('sales.price_override')
  const confirmations = useSaleConfirmations({
    currency: me.currentCompany?.currency,
    describe: (productId) => lines.find((l) => l.productId === productId)?.description,
  })

  const fetchGrid = (productId: number) =>
    queryClient.fetchQuery({
      queryKey: ['masterdata', 'products', 'prices', productId],
      queryFn: () => api.get<PriceGrid>(`/masterdata/products/${productId}/prices`),
      staleTime: 60_000,
    })

  async function pickCustomer(id: number | null) {
    setPickingCustomer(false)
    setChosenCustomerId(id)
    focusScan()
    const target = id ?? comptoir.data?.id
    if (target === undefined || target === null || lines.length === 0) return
    // the lines take the new customer's level prices (the server would anyway)
    try {
      const e = await queryClient.fetchQuery({
        queryKey: [...EXPOSURE_KEY, target],
        queryFn: () => salesApi.exposure(target),
      })
      const current = lines
      const prices = await Promise.all(current.map((l) => levelPriceOf(fetchGrid, l.productId, l.packagingId, e.priceLevelId)))
      setLines((prev) => prev.map((l, i) => (prev[i] === current[i] && prices[i] !== null ? { ...l, unitPriceHt: prices[i] } : l)))
    } catch {
      // prices stay; the server prices the sale anyway
    }
  }

  // ---------- totals (preview; the server's total is the one shown after the sale) ----------
  const cash = paymentMethod === 'CASH'
  const currency = me.currentCompany?.currency ?? 'DZD'
  const totals = previewTotals(
    lines,
    0,
    cash ? { kind: 'brackets', brackets: settings.data?.stampDutyBrackets ?? [] } : { kind: 'none' },
    taxFlags(exposure.data, settings.data?.taxRegime),
  )
  const change = cash ? changeToGive(given, totals.totalTtc) : null

  function focusScan() {
    setTimeout(() => scan.current?.focus(), 0)
  }

  function reset() {
    setLines([])
    setChosenCustomerId(null)
    setPaymentMethod('CASH')
    setCheque({ number: '', bank: '', dueDate: null, drawer: '' })
    setChequeChecked(false)
    setGiven(null)
    setErrors(NO_ERRORS)
    focusScan()
  }

  function showError(error: unknown) {
    const mapped = mapDocumentError(t, error, lines.map((l) => ({ productId: l.productId, sourceLineId: null, lotId: null })))
    const alert = [mapped.alert, ...Object.values(mapped.fields)].filter((x) => x !== null).join(' ')
    setErrors({ fields: {}, lines: mapped.lines, alert: alert === '' ? null : alert })
  }

  // ---------- Encaisser ----------
  async function checkout() {
    if (busy || lines.length === 0) return
    if (depotId === undefined) {
      void message.warning(t('sales.counter.chooseDepotFirst'))
      return
    }
    if (cash && given !== null && change !== null && change < 0) {
      void message.warning(t('sales.counter.notEnoughGiven'))
      return
    }
    if (cash && cashBlocked) {
      if (canOpenSession && depotBoxes.length > 0) setOpeningBox(depotBoxes[0])
      else void message.warning(t('sales.counter.cashClosed'))
      return
    }
    if (paymentMethod === 'CHEQUE' && missingChequeFields(cheque).length > 0) {
      setChequeChecked(true)
      void message.warning(t('sales.counter.chequeRequired'))
      return
    }
    setBusy(true)
    setErrors(NO_ERRORS)
    const amountGiven = given
    const method = paymentMethod
    try {
      const sale = await sendWithConfirmations<SalesDetail>(
        async (flags: SalesConfirmations) => {
          try {
            return await salesApi.counter({
              customerId: chosenCustomerId,
              depotId,
              paymentMethod: method,
              treasuryAccountId: method === 'CARD' || method === 'TRANSFER' ? (bankAccountId ?? null) : null,
              ...(method === 'CHEQUE'
                ? {
                    instrumentNumber: cheque.number.trim(),
                    instrumentBank: cheque.bank.trim(),
                    instrumentDueDate: cheque.dueDate,
                    drawerName: cheque.drawer.trim() === '' ? null : cheque.drawer.trim(),
                  }
                : {}),
              lines: lines.map((l) => ({
                productId: l.productId,
                packagingId: l.packagingId,
                quantity: l.quantity as number,
                unitPriceHt: canOverridePrice ? l.unitPriceHt : null,
                discountPct: 0,
              })),
              ...flags,
            })
          } catch (error) {
            if (isConfirmationError(error)) {
              intercepted.current = error
              setAsking(true)
            } else {
              if ((error as ApiError).code === 'NO_OPEN_CASH_SESSION') {
                setServerSaysClosed(true)
                void queryClient.invalidateQueries({ queryKey: CASH_ACCOUNTS_KEY })
              }
              showError(error)
            }
            return null
          }
        },
        async (error) => {
          const answer = await confirmations.ask(error)
          setAsking(false)
          return answer
        },
        intercepted,
      )
      if (sale === null) return
      const opened = window.open(ticketUrl(sale.id), '_blank')
      if (opened !== null) opened.opener = null
      setLastSale({
        id: sale.id,
        number: sale.number ?? '',
        totalTtc: sale.totals.totalTtc,
        paymentMethod: method,
        change: method === 'CASH' ? changeToGive(amountGiven ?? sale.totals.totalTtc, sale.totals.totalTtc) : null,
        ticketOpened: opened !== null,
      })
      void queryClient.invalidateQueries({ queryKey: ['stock'] })
      void queryClient.invalidateQueries({ queryKey: ['sales'] })
      // the session's cash total (and the payments lists) change with every sale
      void queryClient.invalidateQueries({ queryKey: ['treasury'] })
      void queryClient.invalidateQueries({ queryKey: ['payments'] })
      reset()
    } finally {
      setBusy(false)
      focusScan()
    }
  }

  function askClear() {
    if (lines.length === 0) return
    setAsking(true)
    modal.confirm({
      title: t('sales.counter.clearTitle'),
      content: t('sales.counter.clearText'),
      okText: t('sales.counter.clear'),
      okButtonProps: { danger: true },
      cancelText: t('common.cancel'),
      onOk: () => {
        setAsking(false)
        reset()
      },
      onCancel: () => {
        setAsking(false)
        focusScan()
      },
    })
  }

  function nextPaymentMethod() {
    setPaymentMethod(methods[(methods.indexOf(paymentMethod) + 1) % methods.length])
  }

  // ---------- keyboard: F2 customer, F4 payment, F9 encaisser, Esc clear ----------
  const onKey = useEffectEvent((event: KeyboardEvent) => {
    const dialogOpen = pickingCustomer || asking || confirmations.open || depotId === undefined || openingBox !== null
    if (event.key === 'F2') {
      event.preventDefault()
      if (!dialogOpen) setPickingCustomer(true)
    } else if (event.key === 'F4') {
      event.preventDefault()
      if (!dialogOpen) nextPaymentMethod()
    } else if (event.key === 'F9') {
      event.preventDefault()
      if (!dialogOpen) void checkout()
    } else if (event.key === 'Escape' && !dialogOpen) {
      askClear()
    }
  })
  useEffect(() => {
    const listener = (event: KeyboardEvent) => onKey(event)
    window.addEventListener('keydown', listener)
    return () => window.removeEventListener('keydown', listener)
  }, [])

  const big = { fontSize: 44, lineHeight: 1.1, margin: 0 }
  const shortcuts: [string, string][] = [
    [t('sales.counter.keys.enter'), t('sales.counter.keys.enterText')],
    ['F2', t('sales.counter.keys.customer')],
    ['F4', t('sales.counter.keys.payment')],
    ['F9', t('sales.counter.keys.checkout')],
    [t('sales.counter.keys.esc'), t('sales.counter.keys.clear')],
  ]

  return (
    <Layout style={{ minHeight: '100vh' }}>
      {confirmations.dialog}
      <Layout.Header style={{ background: token.colorBgContainer, paddingInline: 16, height: 'auto', lineHeight: 'normal', paddingBlock: 8 }}>
        <Flex align="center" justify="space-between" gap={12} wrap>
          <Flex align="center" gap={12} wrap>
            <Typography.Title level={3} style={{ margin: 0 }}>
              {t('sales.counter.title')}
            </Typography.Title>
            <Typography.Text type="secondary">{me.currentCompany?.tradeName ?? me.currentCompany?.legalName}</Typography.Text>
            {me.depots.length > 1 ? (
              <Select
                aria-label={t('documents.fields.depot')}
                style={{ minWidth: 200 }}
                value={depotId}
                onChange={chooseDepot}
                options={me.depots.map((d) => ({ value: d.id, label: codeAndName('depot', d) }))}
              />
            ) : (
              depot !== undefined && <Tag>{codeAndName('depot', depot)}</Tag>
            )}
          </Flex>
          <Flex align="center" gap={12}>
            <LanguageSwitch />
            <Typography.Text>{me.user.fullName}</Typography.Text>
            <Link to="/app">{t('sales.counter.leave')}</Link>
          </Flex>
        </Flex>
      </Layout.Header>

      <Layout.Content style={{ padding: 16 }}>
        <Row gutter={[16, 16]}>
          {/* ---------- left: scan + lines ---------- */}
          <Col xs={24} lg={15}>
            <Flex vertical gap={12}>
              <ScanField
                ref={scan}
                size="large"
                autoFocus
                priceLevelId={priceLevelId}
                disabled={depotId === undefined}
                onProduct={(result) => {
                  setLastSale(null)
                  setLines((prev) => addToCounter(prev, result, result.unitPriceHt).lines)
                }}
              />
              {errors.alert !== null && <Alert type="error" showIcon title={errors.alert} closable onClose={() => setErrors(NO_ERRORS)} />}
              <CounterLines
                lines={lines}
                currency={currency}
                lineTotals={totals.lineTotalsHt}
                errors={errors.lines}
                onStep={(index, step) => setLines((prev) => stepQuantity(prev, index, step))}
                onRemove={(index) => {
                  setLines((prev) => prev.filter((_, i) => i !== index))
                  focusScan()
                }}
              />
              <Flex wrap gap={8} data-testid="shortcuts">
                {shortcuts.map(([key, text]) => (
                  <Tag key={key} style={{ fontSize: 13, padding: '2px 8px' }}>
                    <strong>{key}</strong> {text}
                  </Tag>
                ))}
              </Flex>
            </Flex>
          </Col>

          {/* ---------- right: customer, payment, total, Encaisser ---------- */}
          <Col xs={24} lg={9}>
            <Flex vertical gap={12}>
              {lastSale !== null && <LastSalePanel sale={lastSale} currency={currency} />}

              {cashBlocked ? (
                <Alert
                  type="error"
                  showIcon
                  data-testid="cash-closed-banner"
                  title={t('sales.counter.cashClosedTitle')}
                  description={t(canOpenSession ? 'sales.counter.cashClosedText' : 'sales.counter.cashClosedNoRight')}
                  action={
                    canOpenSession && depotBoxes.length > 0 ? (
                      <Button type="primary" onClick={() => setOpeningBox(depotBoxes[0])}>
                        {t('payments.cash.open')}
                      </Button>
                    ) : undefined
                  }
                />
              ) : (
                openBox?.openSession !== undefined && (
                  <Typography.Text type="secondary" data-testid="session-expected">
                    {t('sales.counter.sessionExpected', { box: openBox.code, amount: formatMoney(openBox.openSession.expectedAmount, currency) })}
                  </Typography.Text>
                )
              )}

              <Card
                size="small"
                title={t('sales.counter.customer')}
                extra={<Button onClick={() => setPickingCustomer(true)}>{t('sales.counter.changeCustomer')}</Button>}
                style={isComptoir ? undefined : { borderColor: token.colorWarning, background: token.colorWarningBg }}
              >
                <Typography.Text strong style={{ fontSize: 18 }} data-testid="counter-customer">
                  {isComptoir ? t('sales.counterCustomer') : systemName('customer', exposure.data?.customerName ?? '…')}
                </Typography.Text>
                {!isComptoir && exposure.data !== undefined && (
                  <div style={{ marginTop: 8 }}>
                    <ExposureView exposure={exposure.data} currency={currency} />
                  </div>
                )}
              </Card>

              <Card size="small" title={t('sales.fields.paymentMethod')}>
                <Segmented<PaymentMethod>
                  block
                  aria-label={t('sales.fields.paymentMethod')}
                  value={paymentMethod}
                  onChange={(value) => {
                    setPaymentMethod(value)
                    focusScan()
                  }}
                  options={methods.map((m) => ({ value: m, label: t(`sales.paymentMethods.${m}`) }))}
                />
                {paymentMethod === 'CHEQUE' && (
                  <ChequeInputs value={cheque} onChange={setCheque} showErrors={chequeChecked} />
                )}
                {(paymentMethod === 'CARD' || paymentMethod === 'TRANSFER') && bankOptions.length > 1 && (
                  <Select<number>
                    style={{ width: '100%', marginTop: 8 }}
                    aria-label={t('payments.fields.account')}
                    placeholder={t('payments.fields.account')}
                    value={bankAccountId}
                    onChange={setBankAccountId}
                    options={bankOptions}
                  />
                )}
              </Card>

              <Card size="small">
                <Typography.Text type="secondary">{t('documents.totals.totalTtc')}</Typography.Text>
                <Typography.Title level={1} style={big} data-testid="counter-total">
                  {formatMoney(totals.totalTtc, currency)}
                </Typography.Title>
                {cash && Number(totals.stampDuty) !== 0 && (
                  <Typography.Text type="secondary">
                    {t('documents.totals.stampDuty')}{t('common.colon')}{formatMoney(totals.stampDuty, currency)}
                  </Typography.Text>
                )}
                {cash && (
                  <Flex vertical gap={4} style={{ marginTop: 12 }}>
                    <label htmlFor="counter-given">{t('sales.counter.given')}</label>
                    <DecimalInput
                      id="counter-given"
                      size="large"
                      aria-label={t('sales.counter.given')}
                      value={given}
                      onChange={setGiven}
                      onPressEnter={() => void checkout()}
                      suffix={currency === 'DZD' ? t('money.DZD') : currency}
                    />
                    {change !== null && (
                      <Typography.Text strong type={change < 0 ? 'danger' : 'success'} style={{ fontSize: 20 }} data-testid="counter-change">
                        {t('sales.counter.changeToGive')}{t('common.colon')}{formatMoney(change, currency)}
                      </Typography.Text>
                    )}
                  </Flex>
                )}
              </Card>

              {cash && cashBlocked ? (
                <Button
                  type="primary"
                  danger
                  size="large"
                  block
                  style={{ height: 64, fontSize: 22 }}
                  disabled={!canOpenSession || depotBoxes.length === 0}
                  onClick={() => setOpeningBox(depotBoxes[0] ?? null)}
                >
                  {t('payments.cash.open')}
                </Button>
              ) : (
                <Button
                  type="primary"
                  size="large"
                  block
                  style={{ height: 64, fontSize: 22 }}
                  loading={busy}
                  disabled={lines.length === 0 || depotId === undefined}
                  onClick={() => void checkout()}
                >
                  {t('sales.counter.checkout')}
                </Button>
              )}
            </Flex>
          </Col>
        </Row>
      </Layout.Content>

      {/* F2: another customer */}
      <Modal
        open={pickingCustomer}
        title={t('sales.counter.chooseCustomer')}
        onCancel={() => {
          setPickingCustomer(false)
          focusScan()
        }}
        footer={
          <Button onClick={() => void pickCustomer(null)} type={isComptoir ? 'primary' : 'default'}>
            {t('sales.counter.backToComptoir')}
          </Button>
        }
        destroyOnHidden
      >
        <CustomerSelect
          aria-label={t('documents.fields.customer')}
          autoFocus
          value={chosenCustomerId ?? undefined}
          onChange={(value) => void pickCustomer(value ?? null)}
        />
      </Modal>

      {/* several depots and none chosen yet: choose once */}
      <Modal open={depotId === undefined && me.depots.length > 1} title={t('sales.counter.chooseDepot')} footer={null} closable={false}>
        <Select
          aria-label={t('documents.fields.depot')}
          style={{ width: '100%' }}
          placeholder={t('sales.counter.chooseDepot')}
          onChange={chooseDepot}
          options={me.depots.map((d) => ({ value: d.id, label: codeAndName('depot', d) }))}
        />
      </Modal>
      {me.depots.length === 0 && <Result status="warning" title={t('sales.counter.noDepot')} />}
      <OpenSessionModal
        key={openingBox?.id ?? 'none'}
        box={openingBox}
        currency={currency}
        onClose={() => {
          setOpeningBox(null)
          focusScan()
        }}
        onOpened={() => setServerSaysClosed(false)}
      />
    </Layout>
  )
}

/** Chèque: number, bank and due date required; drawer (tireur) optional. */
function ChequeInputs({ value, onChange, showErrors }: { value: ChequeFields; onChange: (v: ChequeFields) => void; showErrors: boolean }) {
  const { t } = useTranslation()
  const missing = showErrors ? missingChequeFields(value) : []
  return (
    <Flex vertical gap={6} style={{ marginTop: 8 }} data-testid="cheque-fields">
      <Input
        aria-label={t('payments.fields.instrumentNumber')}
        placeholder={t('payments.fields.instrumentNumber')}
        status={missing.includes('number') ? 'error' : undefined}
        value={value.number}
        onChange={(e) => onChange({ ...value, number: e.target.value })}
      />
      <Input
        aria-label={t('payments.fields.instrumentBank')}
        placeholder={t('payments.fields.instrumentBank')}
        status={missing.includes('bank') ? 'error' : undefined}
        value={value.bank}
        onChange={(e) => onChange({ ...value, bank: e.target.value })}
      />
      <DatePicker
        aria-label={t('payments.fields.instrumentDueDate')}
        placeholder={t('payments.fields.instrumentDueDate')}
        format="DD/MM/YYYY"
        status={missing.includes('dueDate') ? 'error' : undefined}
        value={value.dueDate === null ? null : dayjs(value.dueDate)}
        onChange={(d) => onChange({ ...value, dueDate: d === null ? null : d.format('YYYY-MM-DD') })}
      />
      <Input
        aria-label={t('payments.fields.drawerName')}
        placeholder={t('payments.fields.drawerName')}
        value={value.drawer}
        onChange={(e) => onChange({ ...value, drawer: e.target.value })}
      />
      {missing.length > 0 && (
        <Typography.Text type="danger" role="alert">
          {t('sales.counter.chequeRequired')}
        </Typography.Text>
      )}
    </Flex>
  )
}

function LastSalePanel({ sale, currency }: { sale: LastSale; currency: string }) {
  const { t } = useTranslation()
  return (
    <Alert
      type="success"
      showIcon
      data-testid="last-sale"
      title={t('sales.counter.saved', { number: sale.number, total: formatMoney(sale.totalTtc, currency) })}
      description={
        <Flex vertical gap={4}>
          {sale.change !== null && (
            <Typography.Text strong style={{ fontSize: 22 }} data-testid="last-sale-change">
              {t('sales.counter.changeToGive')}{t('common.colon')}{formatMoney(sale.change, currency)}
            </Typography.Text>
          )}
          {!sale.ticketOpened && (
            <Button onClick={() => window.open(ticketUrl(sale.id), '_blank', 'noopener')}>{t('sales.counter.openTicket')}</Button>
          )}
        </Flex>
      }
    />
  )
}

/** The lines of the sale: big rows, − / + on the quantity, delete. */
function CounterLines(props: {
  lines: EditorLine[]
  currency: string
  lineTotals: readonly string[]
  errors: Readonly<Record<number, string>>
  onStep: (index: number, step: 1 | -1) => void
  onRemove: (index: number) => void
}) {
  const { t } = useTranslation()
  const label = (key: string, index: number) => t('documents.lines.inputLabel', { field: t(key), line: index + 1 })
  const cell = (children: ReactNode) => <span style={{ fontSize: 16 }}>{children}</span>
  return (
    <Table<EditorLine>
      rowKey="key"
      size="middle"
      pagination={false}
      dataSource={props.lines}
      scroll={{ x: 'max-content' }}
      locale={{ emptyText: t('sales.counter.empty') }}
      rowClassName={(_line, index) => (props.errors[index] !== undefined ? 'line-error' : '')}
      columns={[
        {
          key: 'product',
          title: t('sales.counter.designation'),
          render: (_v, line, index) => (
            <>
              {cell(
                <>
                  <Typography.Text strong>{line.productCode}</Typography.Text> {line.description}
                </>,
              )}
              {props.errors[index] !== undefined && (
                <Typography.Paragraph type="danger" role="alert" style={{ margin: 0 }}>
                  {props.errors[index]}
                </Typography.Paragraph>
              )}
            </>
          ),
        },
        {
          key: 'quantity',
          title: t('documents.lines.quantity'),
          width: 170,
          render: (_v, line, index) => (
            <Flex align="center" gap={6}>
              <Button aria-label={label('sales.counter.minus', index)} onClick={() => props.onStep(index, -1)} tabIndex={-1}>
                −
              </Button>
              <span style={{ fontSize: 18, minWidth: 40, textAlign: 'center' }} data-testid={`qty-${index}`}>
                {formatQuantity(line.quantity)}
              </span>
              <Button aria-label={label('sales.counter.plus', index)} onClick={() => props.onStep(index, 1)} tabIndex={-1}>
                +
              </Button>
            </Flex>
          ),
        },
        { key: 'price', title: t('documents.lines.unitPriceHt'), align: 'end', render: (_v, line) => cell(formatPrice(line.unitPriceHt)) },
        {
          key: 'total',
          title: t('documents.lines.lineTotalHt'),
          align: 'end',
          render: (_v, _line, index) => cell(formatMoney(props.lineTotals[index] ?? '', props.currency)),
        },
        {
          key: 'remove',
          width: 56,
          render: (_v, _line, index) => (
            <Button type="text" danger tabIndex={-1} aria-label={t('documents.lines.removeLine', { line: index + 1 })} onClick={() => props.onRemove(index)}>
              ✕
            </Button>
          ),
        },
      ]}
    />
  )
}
