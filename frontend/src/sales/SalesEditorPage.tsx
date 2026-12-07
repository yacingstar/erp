/**
 * Ventes: the editor of ONE sales document (proforma, bon de livraison, facture, avoir), built from the reusable
 * blocks of src/documents (useDocumentEditor, ScanField, LinesTable, TotalsPanel, DocumentActionBar, PrintMenu),
 * like PurchaseEditorPage. URL: /app/sales/{proformas|deliveries|invoices|credit-notes}/{id|new}.
 *
 * Sales specifics:
 *  - customer select + side panel (price level, payment terms, credit limit, balance, open deliveries, available);
 *  - unit price from the customer's level (lookup with priceLevelId); WITHOUT sales.price_override the price input is
 *    read only (sent empty: the server fills the level price) and discounts are capped at company maxDiscountPct;
 *  - TVA-exempt / IFU mentions; invoice: payment method required, stamp duty when CASH (+ warning when no bracket);
 *  - margin column and document margin with masterdata.cost.view;
 *  - actions: proforma → Créer BL / Créer facture; BL → Facturer (validated, not invoiced BLs of the customer);
 *    invoice → Créer un avoir (retour / financier); cancel (reason) by DocumentActionBar;
 *  - validation: the server's confirmations (below cost, credit limit) in dialogs, sent again with the flag.
 */
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, App, Button, Card, Checkbox, Col, Flex, Form, Input, Modal, Radio, Result, Row, Select, Skeleton, Tag, Typography } from 'antd'
import { useRef, useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, Navigate, useNavigate, useParams } from 'react-router'
import { api, type ApiError } from '../api/client'
import { useSession } from '../auth/session'
import { DecimalInput } from '../components/DecimalInput'
import { decimalRule, LIMITS, maxLength } from '../crud/rules'
import { DocumentActionBar } from '../documents/DocumentActionBar'
import { DocumentStatusTag } from '../documents/DocumentStatusTag'
import { addScanned, previewTotals } from '../documents/editorLines'
import { dateItem, todayText } from '../documents/dates'
import { CustomerSelect, DateInput, DepotSelect } from '../documents/fields'
import { LinesTable } from '../documents/LinesTable'
import { PrintMenu } from '../documents/PrintMenu'
import { useProductInfos } from '../documents/productLookup'
import { ScanField, type ScanFieldHandle } from '../documents/ScanField'
import { TotalsPanel, type TotalsView } from '../documents/TotalsPanel'
import type { EditorLine } from '../documents/types'
import { useDocumentEditor } from '../documents/useDocumentEditor'
import { formatDate } from '../format/date'
import { formatMoney, formatRate } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import type { PriceGrid } from '../masterdata/types'
import { paymentPath } from '../payments/api'
import { PaidStatusTag } from '../payments/InstrumentStatusTag'
import { KIND_OF_TYPE, SALES_DETAIL_KEY, SALES_KEY, SALES_LIST_KEY, salesApi, salesPath, TYPE_OF_KIND, useSalesSettings } from './api'
import { levelPriceOf } from './counterLogic'
import { EXPOSURE_KEY, useExposure } from './exposure'
import { ExposurePanel } from './ExposurePanel'
import { isConfirmationError, sendWithConfirmations, useSaleConfirmations } from './SaleConfirmations'
import {
  creditNoteFromInvoice,
  creditNoteLines,
  emptyHeader,
  fromDetail,
  invoiceFromDeliveries,
  isFromDeliveries,
  PAYMENT_METHODS,
  priceTyped,
  SALES_HEADER_FIELDS,
  taxFlags,
  toRequest,
  type SalesHeader,
} from './salesDocument'
import type { CustomerExposure, SalesDetail, SalesDocType, SalesRequest } from './types'
import { systemName } from '../i18n/systemLabels'

const half = { xs: 24, md: 12 } as const

export default function SalesEditorPage() {
  const { kind, id } = useParams()
  const docType = TYPE_OF_KIND[kind ?? '']
  const numericId = id === undefined || id === 'new' ? null : Number(id)
  if (docType === undefined || (numericId !== null && !Number.isInteger(numericId))) {
    return <Navigate to="/app/sales/invoices" replace />
  }
  // same component from /new to /12 after the first save (key = the type only): the editor keeps its state
  return <SalesEditor key={docType} docType={docType} id={numericId} />
}

function SalesEditor({ docType, id }: { docType: SalesDocType; id: number | null }) {
  const { t } = useTranslation()
  const { message, modal } = App.useApp()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const { me, hasPermission } = useSession()
  const scan = useRef<ScanFieldHandle>(null)
  const [invoiceMode, setInvoiceMode] = useState<'deliveries' | 'direct' | null>(null)
  const [creating, setCreating] = useState(false)
  const [billing, setBilling] = useState<number[] | null>(null)
  const intercepted = useRef<ApiError | null>(null)

  const canOverridePrice = hasPermission('sales.price_override')
  const canSeeCost = hasPermission('masterdata.cost.view')
  const settings = useSalesSettings()

  const editor = useDocumentEditor<SalesDetail, SalesHeader, SalesRequest>({
    id,
    queryKey: SALES_DETAIL_KEY,
    invalidateKeys: [SALES_LIST_KEY, ['stock'], EXPOSURE_KEY],
    load: salesApi.get,
    create: salesApi.create,
    update: salesApi.update,
    remove: salesApi.remove,
    validate: (docId, flags) => salesApi.validate(docId, flags),
    cancel: salesApi.cancel,
    idOf: (detail) => detail.id,
    fromDetail,
    initial: () => ({ header: emptyHeader(me.depots[0]?.id, todayText()), lines: [] }),
    toRequest: (header, lines) => toRequest(docType, header, lines, { canOverridePrice }),
    headerFields: SALES_HEADER_FIELDS,
    onCreated: (detail) => void navigate(salesPath(docType, detail.id), { replace: true }),
    onDeleted: () => void navigate(`/app/sales/${KIND_OF_TYPE[docType]}`),
  })
  const { detail, header, lines } = editor
  const products = useProductInfos(lines.map((line) => line.productId))
  const exposure = useExposure(header.customerId)
  const confirmations = useSaleConfirmations({
    currency: detail?.currency,
    describe: (productId) => lines.find((l) => l.productId === productId)?.description,
  })

  // ---------- what the user may do ----------
  const status = detail?.status ?? null
  const draft = status === null || status === 'DRAFT'
  const credit = docType === 'CREDIT_NOTE'
  const canEdit = hasPermission(credit ? 'sales.credit_note' : 'sales.create')
  const canValidate = hasPermission(credit ? 'sales.credit_note' : 'sales.validate')
  const canCancel = hasPermission('sales.cancel') && (docType === 'PROFORMA' || docType === 'DELIVERY')
  const editable = draft && canEdit
  const savedMode = detail === undefined ? 'direct' : detail.movesStock ? 'direct' : 'deliveries'
  const mode = docType !== 'INVOICE' ? null : (invoiceMode ?? (isFromDeliveries(docType, header) ? 'deliveries' : savedMode))
  const fromDeliveries = mode === 'deliveries'
  const returning = credit && header.returnsGoods === true
  const linesEditable = editable && !fromDeliveries
  const canScan = linesEditable && !returning && !(credit && (header.sourceDocumentId ?? null) === null)
  const typedPrice = priceTyped(docType, header, canOverridePrice)
  const maxDiscount = canOverridePrice || credit ? null : (settings.data?.maxDiscountPct ?? 0)
  const fromProforma = (docType === 'DELIVERY' || docType === 'INVOICE') && (header.sourceDocumentId ?? null) !== null
  const customerFixed = fromProforma || (fromDeliveries && (header.deliveryIds?.length ?? 0) > 0) || (credit && (header.sourceDocumentId ?? null) !== null)
  const currency = detail?.currency ?? me.currentCompany?.currency ?? 'DZD'
  const cash = docType === 'INVOICE' && header.paymentMethod === 'CASH'

  // ---------- totals: the server's after a save, the live preview while typing ----------
  const customerTax = exposure.data ?? detail?.customer
  const companyRegime = detail?.companyTaxRegime ?? settings.data?.taxRegime
  const flags = taxFlags(customerTax, companyRegime)
  const preview = previewTotals(
    lines,
    header.globalDiscountPct,
    cash ? { kind: 'brackets', brackets: settings.data?.stampDutyBrackets ?? [] } : { kind: 'none' },
    flags,
  )
  const showServer = !editor.dirty && detail !== undefined
  const totals: TotalsView = showServer
    ? { ...detail.totals, taxes: detail.taxes }
    : { ...preview, globalDiscountPct: header.globalDiscountPct }
  const lineTotals = showServer ? detail.lines.map((line) => line.lineTotalHt) : preview.lineTotalsHt
  const serverLines = new Map((detail?.lines ?? []).map((line) => [line.id, line]))

  // ---------- margin (masterdata.cost.view), sources ----------
  const margin = useQuery({
    queryKey: [...SALES_KEY, 'margin', detail?.id, detail?.updatedAt, detail?.status],
    queryFn: ({ signal }) => salesApi.margin(detail?.id as number, signal),
    enabled: canSeeCost && detail !== undefined && docType !== 'CREDIT_NOTE',
  })
  const deliveriesToBill = useQuery({
    queryKey: [...SALES_LIST_KEY, 'not-invoiced', header.customerId],
    queryFn: ({ signal }) => salesApi.deliveriesNotInvoiced(header.customerId as number, signal),
    enabled: docType === 'INVOICE' && fromDeliveries && editable && header.customerId !== undefined,
  })
  const invoicesToCredit = useQuery({
    queryKey: [...SALES_LIST_KEY, 'invoices-of', header.customerId],
    queryFn: ({ signal }) => salesApi.validatedInvoices(header.customerId as number, signal),
    enabled: credit && editable && header.customerId !== undefined,
  })

  // ---------- prices from the customer's level ----------
  const fetchGrid = (productId: number) =>
    queryClient.fetchQuery({
      queryKey: ['masterdata', 'products', 'prices', productId],
      queryFn: () => api.get<PriceGrid>(`/masterdata/products/${productId}/prices`),
      staleTime: 60_000,
    })

  /** The level price of every typed line (not copied from a source): after a customer / packaging change. */
  async function repriceLines(priceLevelId: number | undefined, only?: number) {
    const current = lines
    const prices = await Promise.all(
      current.map((line, index) =>
        line.fromSource || (only !== undefined && only !== index)
          ? Promise.resolve(undefined)
          : levelPriceOf(fetchGrid, line.productId, line.packagingId, priceLevelId),
      ),
    )
    editor.setLines((prev) =>
      prev.map((line, index) => {
        const price = prices[index]
        return price === undefined || prev[index] !== current[index] ? line : { ...line, unitPriceHt: price }
      }),
    )
  }

  function onLineChange(index: number, patch: Partial<EditorLine>) {
    editor.updateLine(index, patch)
    if ('packagingId' in patch) {
      const line = lines[index]
      void levelPriceOf(fetchGrid, line.productId, patch.packagingId ?? null, exposure.data?.priceLevelId).then((price) =>
        editor.setLines((prev) => prev.map((l, i) => (i === index && l.key === line.key ? { ...l, unitPriceHt: price } : l))),
      )
    }
  }

  async function reloadCreditLines(invoiceId: number | null, returnsGoods: boolean) {
    if (invoiceId === null) {
      editor.setLines(() => [])
      return
    }
    try {
      const invoice = await salesApi.get(invoiceId)
      editor.setLines(() => creditNoteLines(invoice, returnsGoods))
    } catch (error) {
      editor.showError(error)
    }
  }

  function onHeaderChange(changed: Partial<SalesHeader>, all: SalesHeader) {
    editor.formProps.onValuesChange(changed, all)
    if ('customerId' in changed) {
      if (docType === 'INVOICE' && (header.deliveryIds?.length ?? 0) > 0) editor.setHeader({ deliveryIds: [] })
      if (credit) {
        editor.setHeader({ sourceDocumentId: null })
        editor.setLines(() => [])
      } else if (changed.customerId !== undefined && lines.length > 0) {
        // the new customer's level: its prices (the server would take them anyway without price_override)
        void queryClient
          .fetchQuery({
            queryKey: [...EXPOSURE_KEY, changed.customerId],
            queryFn: () => salesApi.exposure(changed.customerId as number),
          })
          .then((e: CustomerExposure) => repriceLines(e.priceLevelId))
          .catch(() => undefined)
      }
    }
    if (credit && ('sourceDocumentId' in changed || 'returnsGoods' in changed)) {
      void reloadCreditLines(all.sourceDocumentId ?? null, all.returnsGoods === true)
    }
  }

  function switchInvoiceMode(next: 'deliveries' | 'direct') {
    const apply = () => {
      setInvoiceMode(next)
      editor.setHeader({ deliveryIds: [] })
      editor.setLines(() => [])
    }
    if (lines.length === 0 && (header.deliveryIds?.length ?? 0) === 0) apply()
    else
      modal.confirm({
        title: t('sales.invoiceMode.switchTitle'),
        content: t('sales.invoiceMode.switchText'),
        okText: t('common.continue'),
        cancelText: t('common.cancel'),
        onOk: apply,
      })
  }

  // ---------- validation with the server's confirmations ----------
  async function validateWithConfirmations(): Promise<string | null> {
    const done = await sendWithConfirmations(
      (confirmFlags) =>
        editor.validate({ ...confirmFlags }, (error) => {
          if (!isConfirmationError(error)) return false
          intercepted.current = error
          return true
        }),
      confirmations.ask,
      intercepted,
    )
    return done?.number ?? null
  }

  // ---------- documents made from this one ----------
  async function createFrom(make: () => Promise<SalesDetail>) {
    setCreating(true)
    try {
      const created = await make()
      void queryClient.invalidateQueries({ queryKey: SALES_LIST_KEY })
      void navigate(salesPath(created.docType, created.id))
    } catch (error) {
      editor.showError(error)
    } finally {
      setCreating(false)
    }
  }

  function askCreditNote(invoice: SalesDetail) {
    let returnsGoods = true
    modal.confirm({
      title: t('sales.creditKind.chooseTitle'),
      content: (
        <Radio.Group defaultValue onChange={(event) => (returnsGoods = event.target.value === true)}>
          <Flex vertical gap={8}>
            <Radio value>{t('sales.creditKind.returnsGoods')}</Radio>
            <Radio value={false}>{t('sales.creditKind.financial')}</Radio>
          </Flex>
        </Radio.Group>
      ),
      okText: t('sales.actions.createCreditNote'),
      cancelText: t('common.cancel'),
      onOk: () => {
        const body = creditNoteFromInvoice(invoice, returnsGoods, todayText())
        if (body === null) {
          void message.info(t('sales.nothingToReturn'))
          return
        }
        return createFrom(() => salesApi.create(body))
      },
    })
  }

  // ---------- page ----------
  if (editor.loading) return <Skeleton active paragraph={{ rows: 12 }} />
  if (editor.loadError) {
    return (
      <Result
        status="warning"
        title={errorMessage(t, editor.loadError)}
        extra={<Link to={`/app/sales/${KIND_OF_TYPE[docType]}`}>{t('documents.backToList')}</Link>}
      />
    )
  }

  const marginLines = !editor.dirty && margin.data !== undefined ? margin.data.lines : []
  const extraColumns = [
    ...(status !== null && status !== 'DRAFT' && detail?.movesStock
      ? [
          {
            key: 'lot',
            title: t('documents.lines.lot'),
            render: (_v: unknown, line: EditorLine) => {
              const server = line.id === undefined ? undefined : serverLines.get(line.id)
              return [server?.lotNumber, formatDate(server?.expiryDate)].filter((v) => v !== undefined && v !== '').join(' · ')
            },
          },
        ]
      : []),
    ...(canSeeCost && docType !== 'CREDIT_NOTE'
      ? [
          {
            key: 'margin',
            title: t('sales.margin.column'),
            align: 'end' as const,
            render: (_v: unknown, _line: EditorLine, index: number) => {
              const m = marginLines[index]
              if (m === undefined) return <Typography.Text type="secondary">—</Typography.Text>
              return (
                <Typography.Text type={m.margin < 0 ? 'danger' : undefined} data-margin={index}>
                  {formatMoney(m.margin, currency)}
                  {m.marginPct !== null ? ` (${formatRate(m.marginPct)} %)` : ''}
                </Typography.Text>
              )
            },
          },
        ]
      : []),
  ]

  const deliveryOptions = [
    ...(detail?.deliveries ?? []).map((d) => ({ value: d.id, label: d.number ?? String(d.id) })),
    ...(deliveriesToBill.data ?? [])
      .filter((d) => !(detail?.deliveries ?? []).some((linked) => linked.id === d.id))
      .map((d) => ({ value: d.id, label: `${d.number ?? d.id} — ${formatDate(d.docDate)} — ${formatMoney(d.totalTtc, currency)}` })),
  ]
  const invoiceOptions = (invoicesToCredit.data?.items ?? []).map((inv) => ({
    value: inv.id,
    label: `${inv.number ?? inv.id} — ${formatDate(inv.docDate)} — ${formatMoney(inv.totalTtc, currency)}`,
  }))
  if (detail?.sourceDocumentId !== undefined && credit && !invoiceOptions.some((o) => o.value === detail.sourceDocumentId)) {
    invoiceOptions.unshift({ value: detail.sourceDocumentId, label: detail.sourceDocumentNumber ?? String(detail.sourceDocumentId) })
  }

  const mentions = [
    flags.companyIfu ? t('sales.mentions.companyIfu') : null,
    flags.customerTvaExempt ? t('sales.mentions.customerTvaExemptText') : null,
    !flags.customerTvaExempt && flags.customerIfu ? t('sales.mentions.customerIfuText') : null,
  ].filter((m): m is string => m !== null)

  return (
    <Flex vertical gap={16}>
      {confirmations.dialog}
      {/* ---------- title: type, number, status ---------- */}
      <Flex wrap gap={12} align="center" justify="space-between">
        <Flex wrap gap={8} align="center">
          <Typography.Title level={3} style={{ margin: 0 }}>
            {t(`sales.one.${docType}`)}{' '}
            <span data-testid="document-number">{detail?.number ?? (status === null ? t('documents.newDraft') : t('documents.noNumber'))}</span>
          </Typography.Title>
          {status !== null && <DocumentStatusTag status={status} />}
          {detail?.counterSale && <Tag color="blue">{t('sales.counterSale')}</Tag>}
          {docType === 'DELIVERY' && detail?.invoicedBy !== undefined && <Tag color="cyan">{t('sales.invoiced')}</Tag>}
          {detail?.settlement !== undefined && (
            <>
              <PaidStatusTag status={detail.settlement.status} />
              {detail.settlement.status !== 'PAID' && (
                <Typography.Text data-testid="remaining">
                  {t('payments.remainingValue', { amount: formatMoney(detail.settlement.remainingTtc, currency) })}
                </Typography.Text>
              )}
            </>
          )}
        </Flex>
        <DocumentActionBar
          status={status}
          dirty={editor.dirty}
          busy={editor.busy || creating}
          permissions={{ edit: canEdit, validate: canValidate, cancel: canCancel }}
          currency={currency}
          showStamp={docType === 'INVOICE'}
          onSave={async () => (await editor.save()) !== null}
          prepareValidate={async () => {
            const saved = editor.dirty || detail === undefined ? await editor.save() : detail
            return saved === null ? null : { totals: { ...saved.totals, taxes: saved.taxes } }
          }}
          onValidate={validateWithConfirmations}
          onCancel={editor.cancel}
          onDelete={editor.remove}
          extra={
            <>
              {detail !== undefined && (
                <PrintMenu
                  documentPath={`/sales/documents/${detail.id}`}
                  defaultLanguage={settings.data?.documentLanguage ?? 'FR'}
                  pricesChoice={docType === 'DELIVERY'}
                />
              )}
              {detail?.settlement !== undefined && detail.settlement.remainingTtc > 0 && hasPermission('payments.receive') && (
                <Button
                  type="primary"
                  onClick={() => void navigate(paymentPath('IN', 'new', { partnerId: detail.customer.id, invoiceId: detail.id }))}
                >
                  {t('payments.actions.receive')}
                </Button>
              )}
              {detail?.counterSale && detail.status === 'VALIDATED' && (
                <Button onClick={() => window.open(`/api/sales/documents/${detail.id}/ticket`, '_blank', 'noopener')}>
                  {t('sales.counter.ticket')}
                </Button>
              )}
              {docType === 'PROFORMA' && status === 'VALIDATED' && hasPermission('sales.create') && (
                <>
                  <Button loading={creating} onClick={() => void createFrom(() => salesApi.convert(detail!.id, 'DELIVERY'))}>
                    {t('sales.actions.createDelivery')}
                  </Button>
                  <Button loading={creating} onClick={() => void createFrom(() => salesApi.convert(detail!.id, 'INVOICE'))}>
                    {t('sales.actions.createInvoice')}
                  </Button>
                </>
              )}
              {docType === 'DELIVERY' && status === 'VALIDATED' && detail?.invoicedBy === undefined && hasPermission('sales.create') && (
                <Button loading={creating} onClick={() => setBilling([detail!.id])}>
                  {t('sales.actions.bill')}
                </Button>
              )}
              {docType === 'INVOICE' && status === 'VALIDATED' && hasPermission('sales.credit_note') && (
                <Button loading={creating} onClick={() => askCreditNote(detail as SalesDetail)}>
                  {t('sales.actions.createCreditNote')}
                </Button>
              )}
            </>
          }
        />
      </Flex>

      {detail?.cancelReason && <Alert type="error" showIcon title={t('documents.cancelledBecause', { reason: detail.cancelReason })} />}
      {editor.errors.alert !== null && <Alert type="error" showIcon title={editor.errors.alert} />}
      {mentions.length > 0 && (
        <Alert type="info" showIcon title={<span data-testid="tax-mentions">{mentions.join(' · ')}</span>} />
      )}
      {cash && detail?.stampDutyNoBracket === true && !editor.dirty && (
        <Alert type="warning" showIcon title={t('sales.stampDutyNoBracket')} />
      )}

      {/* ---------- header + customer panel ---------- */}
      <Row gutter={[16, 16]}>
        <Col xs={24} lg={16}>
          <Card size="small">
            <Form<SalesHeader> form={editor.form} onValuesChange={onHeaderChange} layout="vertical" disabled={!editable} initialValues={header}>
              <Row gutter={16}>
                <Col {...half}>
                  <Form.Item name="customerId" label={t('documents.fields.customer')} rules={[{ required: true, message: t('validation.required') }]}>
                    <CustomerSelect currentLabel={detail?.customer.name} disabled={!editable || customerFixed} />
                  </Form.Item>
                </Col>
                <Col {...half}>
                  <Form.Item
                    name="depotId"
                    label={t('documents.fields.depot')}
                    extra={credit && editable ? t('sales.creditDepotHelp') : undefined}
                    rules={credit ? [] : [{ required: true, message: t('validation.required') }]}
                  >
                    <DepotSelect currentLabel={detail?.depotCode} disabled={!editable} allowClear={credit} />
                  </Form.Item>
                </Col>
                <Col {...half}>
                  <Form.Item name="docDate" label={t('documents.fields.docDate')} {...dateItem}>
                    <DateInput />
                  </Form.Item>
                </Col>
                {(docType === 'INVOICE' || docType === 'PROFORMA') && (
                  <Col {...half}>
                    <Form.Item name="dueDate" label={t('documents.fields.dueDate')} extra={editable ? t('sales.dueDateHelp') : undefined} {...dateItem}>
                      <DateInput />
                    </Form.Item>
                  </Col>
                )}
                {(docType === 'INVOICE' || docType === 'PROFORMA') && (
                  <Col {...half}>
                    <Form.Item
                      name="paymentMethod"
                      label={t('sales.fields.paymentMethod')}
                      rules={docType === 'INVOICE' ? [{ required: true, message: t('validation.required') }] : []}
                    >
                      <Select
                        aria-label={t('sales.fields.paymentMethod')}
                        allowClear={docType === 'PROFORMA'}
                        options={PAYMENT_METHODS.map((m) => ({ value: m, label: t(`sales.paymentMethods.${m}`) }))}
                      />
                    </Form.Item>
                  </Col>
                )}
                <Col {...half}>
                  <Form.Item
                    name="globalDiscountPct"
                    label={t('documents.fields.globalDiscountPct')}
                    extra={maxDiscount !== null && editable ? t('sales.maxDiscountHint', { max: formatRate(maxDiscount) }) : undefined}
                    rules={[decimalRule(t, { min: 0, max: maxDiscount !== null && !fromProforma ? maxDiscount : 100, maxDecimals: 2 })]}
                  >
                    <DecimalInput suffix="%" />
                  </Form.Item>
                </Col>

                {fromProforma && detail?.sourceDocumentId !== undefined && (
                  <Col {...half}>
                    <Form.Item label={t('sales.fields.fromProforma')}>
                      <Link to={salesPath('PROFORMA', detail.sourceDocumentId)}>{detail.sourceDocumentNumber}</Link>
                    </Form.Item>
                  </Col>
                )}
                {detail?.invoicedBy !== undefined && (
                  <Col {...half}>
                    <Form.Item label={t('sales.fields.invoicedBy')}>
                      <Link to={salesPath('INVOICE', detail.invoicedBy.id)}>{detail.invoicedBy.number ?? t('documents.noNumber')}</Link>
                    </Form.Item>
                  </Col>
                )}
                {(detail?.derived ?? []).length > 0 && (
                  <Col {...half}>
                    <Form.Item label={t('sales.fields.derived')}>
                      <Flex wrap gap={8}>
                        {detail?.derived?.map((d) => (
                          <Link key={d.id} to={salesPath(d.docType, d.id)}>
                            {`${t(`sales.short.${d.docType}`)} ${d.number ?? t('documents.noNumber')}`}
                            {d.status === 'CANCELLED' ? ` (${t('documents.status.CANCELLED')})` : ''}
                          </Link>
                        ))}
                      </Flex>
                    </Form.Item>
                  </Col>
                )}

                {credit && (
                  <>
                    <Col {...half}>
                      <Form.Item name="sourceDocumentId" label={t('sales.fields.creditedInvoice')} rules={[{ required: true, message: t('validation.required') }]}>
                        <Select
                          options={invoiceOptions}
                          placeholder={header.customerId === undefined ? t('sales.chooseCustomerFirst') : undefined}
                          loading={invoicesToCredit.isFetching}
                        />
                      </Form.Item>
                    </Col>
                    <Col {...half}>
                      <Form.Item name="returnsGoods" label={t('sales.fields.creditKind')}>
                        <Radio.Group>
                          <Radio value>{t('sales.creditKind.returnsGoods')}</Radio>
                          <Radio value={false}>{t('sales.creditKind.financial')}</Radio>
                        </Radio.Group>
                      </Form.Item>
                    </Col>
                  </>
                )}

                {docType === 'INVOICE' && !fromProforma && (
                  <Col xs={24}>
                    <Form.Item label={t('sales.invoiceMode.label')}>
                      <Radio.Group value={mode} onChange={(event) => switchInvoiceMode(event.target.value as 'deliveries' | 'direct')}>
                        <Radio value="direct">{t('sales.invoiceMode.direct')}</Radio>
                        <Radio value="deliveries">{t('sales.invoiceMode.fromDeliveries')}</Radio>
                      </Radio.Group>
                    </Form.Item>
                    {fromDeliveries && (
                      <Form.Item name="deliveryIds" label={t('sales.fields.deliveries')} extra={editable ? t('sales.deliveriesHelp') : undefined}>
                        <Select
                          mode="multiple"
                          aria-label={t('sales.fields.deliveries')}
                          options={deliveryOptions}
                          loading={deliveriesToBill.isFetching}
                          placeholder={header.customerId === undefined ? t('sales.chooseCustomerFirst') : t('sales.chooseDeliveries')}
                        />
                      </Form.Item>
                    )}
                  </Col>
                )}

                <Col xs={24}>
                  <Form.Item name="notes" label={t('fields.notes')} rules={[maxLength(t, LIMITS.NOTES)]}>
                    <Input.TextArea autoSize={{ minRows: 1, maxRows: 4 }} />
                  </Form.Item>
                </Col>
              </Row>
            </Form>
          </Card>
        </Col>
        <Col xs={24} lg={8}>
          <ExposurePanel customerId={header.customerId} currency={currency} />
        </Col>
      </Row>

      {/* ---------- lines ---------- */}
      <Card size="small" title={t('documents.lines.title')}>
        <Flex vertical gap={12}>
          {canScan && (
            <ScanField
              ref={scan}
              priceLevelId={exposure.data?.priceLevelId}
              onProduct={(result) => editor.setLines((prev) => addScanned(prev, result, result.unitPriceHt).lines)}
            />
          )}
          {linesEditable && (!typedPrice || maxDiscount !== null) && (
            <Typography.Text type="secondary" data-testid="price-rules">
              {[!typedPrice ? t('sales.priceLockedHint') : null, maxDiscount !== null ? t('sales.maxDiscountHint', { max: formatRate(maxDiscount) }) : null]
                .filter((x) => x !== null)
                .join(' · ')}
            </Typography.Text>
          )}
          {fromDeliveries && editable && lines.length === 0 && (
            <Typography.Text type="secondary">{t('sales.deliveryLinesAfterSave')}</Typography.Text>
          )}
          <LinesTable
            lines={lines}
            products={products}
            editable={linesEditable}
            options={{ lots: 'none', packaging: true, prices: true, priceEditable: typedPrice, maxDiscountPct: maxDiscount }}
            lineTotals={lineTotals}
            currency={currency}
            errors={editor.errors.lines}
            onChange={onLineChange}
            onRemove={editor.removeLine}
            extraColumns={extraColumns}
            onLastEnter={() => scan.current?.focus()}
          />
        </Flex>
      </Card>

      {/* ---------- totals (+ margin) ---------- */}
      <Flex wrap gap={16} align="start" justify="end">
        <TotalsPanel
          totals={totals}
          currency={currency}
          showStamp={cash || (docType === 'INVOICE' && Number(totals.stampDuty) !== 0)}
          preview={!showServer}
          extra={
            canSeeCost && margin.data !== undefined && !editor.dirty ? (
              <Typography.Text type={margin.data.margin < 0 ? 'danger' : 'secondary'} data-total="margin">
                {t(margin.data.estimated ? 'sales.margin.documentEstimated' : 'sales.margin.document', {
                  amount: formatMoney(margin.data.margin, currency),
                  pct: margin.data.marginPct === null ? '—' : formatRate(margin.data.marginPct),
                })}
              </Typography.Text>
            ) : null
          }
        />
      </Flex>

      {detail?.validatedAt !== undefined && (
        <Typography.Text type="secondary">
          {t('documents.validatedAt', { date: formatDate(detail.validatedAt.slice(0, 10)) })}
          {detail.dueDate !== undefined ? ` · ${t('documents.dueDateValue', { date: formatDate(detail.dueDate) })}` : ''}
        </Typography.Text>
      )}

      {billing !== null && detail !== undefined && (
        <BillDeliveriesModal
          delivery={detail}
          initial={billing}
          onClose={() => setBilling(null)}
          onCreate={(ids) =>
            createFrom(() => salesApi.create(invoiceFromDeliveries(detail.customer.id, detail.depotId, ids, todayText())))
          }
        />
      )}
    </Flex>
  )
}

/** "Facturer": the customer's validated delivery notes not invoiced yet; the current one is ticked. */
function BillDeliveriesModal(props: {
  delivery: SalesDetail
  initial: number[]
  onClose: () => void
  onCreate: (ids: number[]) => Promise<void>
}) {
  const { t } = useTranslation()
  const [chosen, setChosen] = useState<number[]>(props.initial)
  const [busy, setBusy] = useState(false)
  const list = useQuery({
    queryKey: [...SALES_LIST_KEY, 'not-invoiced', props.delivery.customer.id],
    queryFn: ({ signal }) => salesApi.deliveriesNotInvoiced(props.delivery.customer.id, signal),
  })
  const currency = props.delivery.currency
  return (
    <ModalShell
      title={t('sales.bill.title', { customer: systemName('customer', props.delivery.customer.name) })}
      okText={t('sales.bill.create')}
      okDisabled={chosen.length === 0}
      busy={busy}
      onCancel={props.onClose}
      onOk={async () => {
        setBusy(true)
        try {
          await props.onCreate(chosen)
          props.onClose()
        } finally {
          setBusy(false)
        }
      }}
    >
      <Typography.Paragraph>{t('sales.bill.text')}</Typography.Paragraph>
      {list.isPending ? (
        <Skeleton active />
      ) : (
        <Checkbox.Group value={chosen} onChange={(values) => setChosen(values as number[])}>
          <Flex vertical gap={6}>
            {(list.data ?? []).map((d) => (
              <Checkbox key={d.id} value={d.id}>
                {`${d.number ?? d.id} — ${formatDate(d.docDate)} — ${formatMoney(d.totalTtc, currency)}`}
              </Checkbox>
            ))}
          </Flex>
        </Checkbox.Group>
      )}
    </ModalShell>
  )
}

function ModalShell(props: {
  title: string
  okText: string
  okDisabled?: boolean
  busy: boolean
  onOk: () => void
  onCancel: () => void
  children: ReactNode
}) {
  const { t } = useTranslation()
  return (
    <Modal
      open
      title={props.title}
      okText={props.okText}
      cancelText={t('common.cancel')}
      okButtonProps={{ disabled: props.okDisabled }}
      confirmLoading={props.busy}
      onOk={props.onOk}
      onCancel={props.onCancel}
      destroyOnHidden
    >
      {props.children}
    </Modal>
  )
}
