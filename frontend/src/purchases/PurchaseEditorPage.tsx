/**
 * Achats: the editor of ONE purchase document (commande, réception, facture fournisseur, avoir fournisseur), built
 * from the reusable blocks of src/documents (useDocumentEditor, ScanField, LinesTable, TotalsPanel,
 * DocumentActionBar). URL: /app/purchases/{orders|receipts|invoices|credit-notes}/{id|new}.
 *
 * What depends on the type:
 *  - ORDER: per line ordered / received / remaining (validated), reception status; "Réceptionner" makes a reception
 *    draft with the remaining quantities;
 *  - RECEIPT: lot + expiry for tracked products, landed costs (draft), unit cost per line after validation (only
 *    with masterdata.cost.view);
 *  - INVOICE: supplier's invoice number + date, stamp duty typed from the bill; "Depuis réceptions" (lines copied by
 *    the server) or direct (moves stock like a reception, landed costs); "Créer un avoir";
 *  - CREDIT_NOTE: from a validated invoice of the supplier, "retour marchandise" (goods go back, lines = what can
 *    still be returned) or "financier" (price correction).
 */
import { useQuery } from '@tanstack/react-query'
import { Alert, App, Button, Card, Col, Flex, Form, Input, Radio, Result, Row, Select, Skeleton, Typography } from 'antd'
import { useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, Navigate, useNavigate, useParams } from 'react-router'
import { useSession } from '../auth/session'
import { DecimalInput } from '../components/DecimalInput'
import { decimalRule, LIMITS, maxLength } from '../crud/rules'
import { DocumentActionBar } from '../documents/DocumentActionBar'
import { DocumentStatusTag } from '../documents/DocumentStatusTag'
import { addScanned, previewTotals, validNumber } from '../documents/editorLines'
import { dateItem, todayText } from '../documents/dates'
import { DateInput, DepotSelect, SupplierSelect } from '../documents/fields'
import { LinesTable } from '../documents/LinesTable'
import { PrintMenu } from '../documents/PrintMenu'
import { useProductInfos } from '../documents/productLookup'
import { ScanField, type ScanFieldHandle } from '../documents/ScanField'
import { TotalsPanel, type TotalsView } from '../documents/TotalsPanel'
import type { EditorLine } from '../documents/types'
import { useDocumentEditor } from '../documents/useDocumentEditor'
import { formatDate } from '../format/date'
import { formatMoney, formatPrice, formatQuantity } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import { useSalesSettings } from '../sales/api'
import { KIND_OF_TYPE, PURCHASE_DETAIL_KEY, PURCHASE_LIST_KEY, purchasePath, purchasesApi, TYPE_OF_KIND } from './api'
import { LandedCostsPanel } from './LandedCostsPanel'
import {
  creditNoteFromInvoice,
  creditNoteLines,
  emptyHeader,
  fromDetail,
  isFromReceipts,
  lastPurchasePrice,
  PURCHASE_HEADER_FIELDS,
  receptionFromOrder,
  toRequest,
  type PurchaseHeader,
} from './purchaseDocument'
import { paymentPath } from '../payments/api'
import { PaidStatusTag } from '../payments/InstrumentStatusTag'
import { ReceptionStatusTag } from './ReceptionStatusTag'
import { ReasonModal } from '../payments/ReasonModal'
import type { PaymentMethod, PurchaseDetail, PurchaseDocType, PurchaseRequest } from './types'
import { unitCode } from '../i18n/systemLabels'

const third = { xs: 24, md: 8 } as const
const PAYMENT_METHODS: PaymentMethod[] = ['CASH', 'CHEQUE', 'TRANSFER', 'CARD', 'TERM']

export default function PurchaseEditorPage() {
  const { kind, id } = useParams()
  const docType = TYPE_OF_KIND[kind ?? '']
  const numericId = id === undefined || id === 'new' ? null : Number(id)
  if (docType === undefined || (numericId !== null && !Number.isInteger(numericId))) {
    return <Navigate to="/app/purchases/orders" replace />
  }
  // same component from /new to /12 after the first save (key = the type only): the editor keeps its state
  return <PurchaseEditor key={docType} docType={docType} id={numericId} />
}

function PurchaseEditor({ docType, id }: { docType: PurchaseDocType; id: number | null }) {
  const { t } = useTranslation()
  const { message, modal } = App.useApp()
  const navigate = useNavigate()
  const { me, hasPermission } = useSession()
  const scan = useRef<ScanFieldHandle>(null)
  // the company's default print language (GET /sales/settings is readable with purchases.view)
  const printSettings = useSalesSettings()
  const [invoiceMode, setInvoiceMode] = useState<'receipts' | 'direct' | null>(null)
  const [creating, setCreating] = useState(false)
  const [closeOpen, setCloseOpen] = useState(false)

  const editor = useDocumentEditor<PurchaseDetail, PurchaseHeader, PurchaseRequest>({
    id,
    queryKey: PURCHASE_DETAIL_KEY,
    invalidateKeys: [PURCHASE_LIST_KEY, ['stock']],
    load: purchasesApi.get,
    create: purchasesApi.create,
    update: purchasesApi.update,
    remove: purchasesApi.remove,
    validate: purchasesApi.validate,
    cancel: purchasesApi.cancel,
    idOf: (detail) => detail.id,
    fromDetail,
    initial: () => ({ header: emptyHeader(me.depots[0]?.id, todayText()), lines: [] }),
    toRequest: (header, lines) => toRequest(docType, header, lines),
    headerFields: PURCHASE_HEADER_FIELDS,
    onCreated: (detail) => void navigate(purchasePath(docType, detail.id), { replace: true }),
    onDeleted: () => void navigate(`/app/purchases/${KIND_OF_TYPE[docType]}`),
  })
  const { detail, header, lines } = editor
  const products = useProductInfos(lines.map((line) => line.productId))

  // ---------- what the user may do ----------
  const status = detail?.status ?? null
  const draft = status === null || status === 'DRAFT'
  const canEdit = hasPermission(docType === 'CREDIT_NOTE' ? 'purchases.credit_note' : 'purchases.create')
  const canValidate = hasPermission(docType === 'CREDIT_NOTE' ? 'purchases.credit_note' : 'purchases.validate')
  const canCancel = hasPermission('purchases.cancel') && (docType === 'ORDER' || docType === 'RECEIPT')
  const editable = draft && canEdit
  // invoice: from receptions (new invoices start there) or direct; a saved invoice keeps its kind
  const savedMode = detail === undefined ? 'receipts' : detail.movesStock ? 'direct' : 'receipts'
  const mode = docType !== 'INVOICE' ? null : (invoiceMode ?? (isFromReceipts(docType, header) ? 'receipts' : savedMode))
  const fromReceipts = mode === 'receipts'
  const returning = docType === 'CREDIT_NOTE' && header.returnsGoods === true
  const movesStock = docType === 'RECEIPT' || (docType === 'INVOICE' && !fromReceipts) || returning
  const linesEditable = editable && !fromReceipts
  const canScan = linesEditable && !returning && !(docType === 'CREDIT_NOTE' && header.sourceDocumentId === null)
  const showCost = hasPermission('masterdata.cost.view') && status === 'VALIDATED' && movesStock

  // ---------- totals: the server's after a save, the live preview while typing ----------
  const preview = previewTotals(
    lines,
    header.globalDiscountPct,
    docType === 'INVOICE' ? { kind: 'fixed', amount: validNumber(header.stampDuty) } : { kind: 'none' },
  )
  const showServer = !editor.dirty && detail !== undefined
  const totals: TotalsView = showServer
    ? { ...detail.totals, taxes: detail.taxes }
    : { ...preview, globalDiscountPct: header.globalDiscountPct }
  const lineTotals = showServer ? detail.lines.map((line) => line.lineTotalHt) : preview.lineTotalsHt
  const serverLines = new Map((detail?.lines ?? []).map((line) => [line.id, line]))
  const currency = detail?.currency ?? me.currentCompany?.currency ?? 'DZD'

  // ---------- sources: receptions to invoice, invoices to credit ----------
  const receiptsToInvoice = useQuery({
    queryKey: [...PURCHASE_LIST_KEY, 'not-invoiced', header.supplierId],
    queryFn: ({ signal }) => purchasesApi.receiptsNotInvoiced(header.supplierId as number, signal),
    enabled: docType === 'INVOICE' && fromReceipts && editable && header.supplierId !== undefined,
  })
  const invoicesToCredit = useQuery({
    queryKey: [...PURCHASE_LIST_KEY, 'invoices-of', header.supplierId],
    queryFn: ({ signal }) => purchasesApi.validatedInvoices(header.supplierId as number, signal),
    enabled: docType === 'CREDIT_NOTE' && editable && header.supplierId !== undefined,
  })

  async function reloadCreditLines(invoiceId: number | null, returnsGoods: boolean) {
    if (invoiceId === null) {
      editor.setLines(() => [])
      return
    }
    try {
      const invoice = await purchasesApi.get(invoiceId)
      editor.setLines(() => creditNoteLines(invoice, returnsGoods))
    } catch (error) {
      editor.showError(error)
    }
  }

  function onHeaderChange(changed: Partial<PurchaseHeader>, all: PurchaseHeader) {
    editor.formProps.onValuesChange(changed, all)
    if ('supplierId' in changed) {
      // the sources belong to the supplier: start again
      if (docType === 'INVOICE' && header.receiptIds.length > 0) editor.setHeader({ receiptIds: [] })
      if (docType === 'CREDIT_NOTE') {
        editor.setHeader({ sourceDocumentId: null })
        editor.setLines(() => [])
      }
    }
    if (docType === 'CREDIT_NOTE' && ('sourceDocumentId' in changed || 'returnsGoods' in changed)) {
      void reloadCreditLines(all.sourceDocumentId ?? null, all.returnsGoods === true)
    }
  }

  function switchInvoiceMode(next: 'receipts' | 'direct') {
    const apply = () => {
      setInvoiceMode(next)
      editor.setHeader({ receiptIds: [] })
      editor.setLines(() => [])
    }
    if (lines.length === 0 && header.receiptIds.length === 0) apply()
    else
      modal.confirm({
        title: t('purchases.invoiceMode.switchTitle'),
        content: t('purchases.invoiceMode.switchText'),
        okText: t('common.continue'),
        cancelText: t('common.cancel'),
        onOk: apply,
      })
  }

  // ---------- documents made from this one ----------
  async function createFrom(body: PurchaseRequest | null) {
    if (body === null) {
      void message.info(t('purchases.nothingLeft'))
      return
    }
    setCreating(true)
    try {
      const created = await purchasesApi.create(body)
      void navigate(purchasePath(created.docType, created.id))
    } catch (error) {
      editor.showError(error)
    } finally {
      setCreating(false)
    }
  }

  function askCreditNote(invoice: PurchaseDetail) {
    let returnsGoods = true
    modal.confirm({
      title: t('purchases.creditKind.chooseTitle'),
      content: (
        <Radio.Group defaultValue onChange={(event) => (returnsGoods = event.target.value === true)}>
          <Flex vertical gap={8}>
            <Radio value>{t('purchases.creditKind.returnsGoods')}</Radio>
            <Radio value={false}>{t('purchases.creditKind.financial')}</Radio>
          </Flex>
        </Radio.Group>
      ),
      okText: t('purchases.createCreditNote'),
      cancelText: t('common.cancel'),
      onOk: () => createFrom(creditNoteFromInvoice(invoice, returnsGoods, todayText())),
    })
  }

  // ---------- page ----------
  if (editor.loading) return <Skeleton active paragraph={{ rows: 12 }} />
  if (editor.loadError) {
    return <Result status="warning" title={errorMessage(t, editor.loadError)} extra={<Link to={`/app/purchases/${KIND_OF_TYPE[docType]}`}>{t('documents.backToList')}</Link>} />
  }

  const extraColumns = [
    ...(docType === 'ORDER' && status !== null && status !== 'DRAFT'
      ? [
          { key: 'ordered', title: t('purchases.lines.ordered'), render: (_v: unknown, line: EditorLine) => baseQty(line, 'qtyBase') },
          { key: 'received', title: t('purchases.lines.received'), render: (_v: unknown, line: EditorLine) => baseQty(line, 'receivedQtyBase') },
          { key: 'remaining', title: t('purchases.lines.remaining'), render: (_v: unknown, line: EditorLine) => baseQty(line, 'remainingQtyBase') },
        ]
      : []),
    ...(showCost
      ? [
          {
            key: 'unitCost',
            title: t('purchases.lines.unitCost'),
            render: (_v: unknown, line: EditorLine) => {
              const server = line.id === undefined ? undefined : serverLines.get(line.id)
              return server?.unitCost === undefined ? '' : `${formatPrice(server.unitCost)} / ${unitCode(server.baseUnitCode)}`
            },
          },
        ]
      : []),
  ]

  function baseQty(line: EditorLine, field: 'qtyBase' | 'receivedQtyBase' | 'remainingQtyBase') {
    const server = line.id === undefined ? undefined : serverLines.get(line.id)
    return server === undefined ? '' : `${formatQuantity(server[field] ?? 0)} ${unitCode(server.baseUnitCode)}`
  }

  const receiptOptions = [
    ...(detail?.receipts ?? []).map((r) => ({ value: r.id, label: r.number ?? String(r.id) })),
    ...(receiptsToInvoice.data ?? [])
      .filter((r) => !(detail?.receipts ?? []).some((linked) => linked.id === r.id))
      .map((r) => ({ value: r.id, label: `${r.number ?? r.id} — ${formatDate(r.docDate)}` })),
  ]
  const invoiceOptions = (invoicesToCredit.data?.items ?? []).map((inv) => ({
    value: inv.id,
    label: `${inv.number ?? inv.id} — ${inv.supplierInvoiceNumber ?? ''} — ${formatDate(inv.docDate)}`,
  }))
  if (detail?.sourceDocumentId !== undefined && !invoiceOptions.some((o) => o.value === detail.sourceDocumentId)) {
    invoiceOptions.unshift({ value: detail.sourceDocumentId, label: detail.sourceDocumentNumber ?? String(detail.sourceDocumentId) })
  }
  const sourceFixed = docType === 'RECEIPT' && header.sourceDocumentId !== null

  return (
    <Flex vertical gap={16}>
      {/* ---------- title: type, number, status ---------- */}
      <Flex wrap gap={12} align="center" justify="space-between">
        <Flex wrap gap={8} align="center">
          <Typography.Title level={3} style={{ margin: 0 }}>
            {t(`purchases.one.${docType}`)}{' '}
            <span data-testid="document-number">{detail?.number ?? (status === null ? t('documents.newDraft') : t('documents.noNumber'))}</span>
          </Typography.Title>
          {status !== null && <DocumentStatusTag status={status} />}
          {detail?.receptionStatus !== undefined && <ReceptionStatusTag status={detail.receptionStatus} />}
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
          onValidate={async () => (await editor.validate())?.number ?? null}
          onCancel={editor.cancel}
          onDelete={editor.remove}
          extra={
            <>
              {docType === 'ORDER' && detail !== undefined && (
                <PrintMenu
                  documentPath={`/purchases/documents/${detail.id}`}
                  defaultLanguage={printSettings.data?.documentLanguage ?? 'FR'}
                  pricesChoice
                />
              )}
              {docType === 'ORDER' && detail?.receptionStatus === 'PARTIALLY_RECEIVED' && canCancel && (
                <Button onClick={() => setCloseOpen(true)}>{t('purchases.close.button')}</Button>
              )}
              {docType === 'ORDER' && status === 'VALIDATED' && detail?.receptionStatus !== 'FULLY_RECEIVED' && detail?.receptionStatus !== 'CLOSED' && hasPermission('purchases.create') && (
                <Button loading={creating} onClick={() => void createFrom(receptionFromOrder(detail as PurchaseDetail, todayText()))}>
                  {t('purchases.receive')}
                </Button>
              )}
              {detail?.settlement !== undefined && detail.settlement.remainingTtc > 0 && hasPermission('payments.pay') && (
                <Button
                  type="primary"
                  onClick={() => void navigate(paymentPath('OUT', 'new', { partnerId: detail.supplier.id, invoiceId: detail.id }))}
                >
                  {t('payments.actions.pay')}
                </Button>
              )}
              {docType === 'INVOICE' && status === 'VALIDATED' && hasPermission('purchases.credit_note') && (
                <Button loading={creating} onClick={() => askCreditNote(detail as PurchaseDetail)}>
                  {t('purchases.createCreditNote')}
                </Button>
              )}
            </>
          }
        />
      </Flex>

      {detail?.cancelReason && <Alert type="error" showIcon title={t('documents.cancelledBecause', { reason: detail.cancelReason })} />}
      {detail?.closeReason && <Alert type="info" showIcon title={t('purchases.close.closedBecause', { reason: detail.closeReason })} />}
      <ReasonModal
        open={closeOpen}
        title={t('purchases.close.title')}
        text={t('purchases.close.text')}
        okText={t('purchases.close.button')}
        onClose={() => setCloseOpen(false)}
        onConfirm={async (reason) => {
          try {
            editor.showDetail(await purchasesApi.close((detail as PurchaseDetail).id, reason))
            void message.success(t('purchases.close.done'))
            return true
          } catch (error) {
            void message.error(errorMessage(t, error))
            return false
          }
        }}
      />
      {editor.errors.alert !== null && <Alert type="error" showIcon title={editor.errors.alert} />}

      {/* ---------- header ---------- */}
      <Card size="small">
        <Form<PurchaseHeader>
          form={editor.form}
          onValuesChange={onHeaderChange}
          layout="vertical"
          disabled={!editable}
          initialValues={header}
        >
          <Row gutter={16}>
            <Col {...third}>
              <Form.Item name="supplierId" label={t('documents.fields.supplier')} rules={[{ required: true, message: t('validation.required') }]}>
                <SupplierSelect currentLabel={detail?.supplier.name} disabled={!editable || sourceFixed} />
              </Form.Item>
            </Col>
            <Col {...third}>
              <Form.Item name="depotId" label={t('documents.fields.depot')} rules={[{ required: true, message: t('validation.required') }]}>
                <DepotSelect currentLabel={detail?.depotCode} disabled={!editable || sourceFixed} />
              </Form.Item>
            </Col>
            <Col {...third}>
              <Form.Item name="docDate" label={t('documents.fields.docDate')} {...dateItem}>
                <DateInput />
              </Form.Item>
            </Col>
            {(docType === 'ORDER' || docType === 'INVOICE') && (
              <Col {...third}>
                <Form.Item name="dueDate" label={t('documents.fields.dueDate')} extra={editable ? t('purchases.dueDateHelp') : undefined} {...dateItem}>
                  <DateInput />
                </Form.Item>
              </Col>
            )}
            {(docType === 'INVOICE' || docType === 'CREDIT_NOTE') && (
              <>
                <Col {...third}>
                  <Form.Item
                    name="supplierInvoiceNumber"
                    label={t(docType === 'INVOICE' ? 'purchases.fields.supplierInvoiceNumber' : 'purchases.fields.supplierCreditNumber')}
                    extra={editable ? t('purchases.requiredToValidate') : undefined}
                    rules={[maxLength(t, LIMITS.CODE)]}
                  >
                    <Input />
                  </Form.Item>
                </Col>
                <Col {...third}>
                  <Form.Item name="supplierInvoiceDate" label={t('purchases.fields.supplierInvoiceDate')} {...dateItem}>
                    <DateInput />
                  </Form.Item>
                </Col>
              </>
            )}
            {docType === 'INVOICE' && (
              <>
                <Col {...third}>
                  <Form.Item name="paymentMethod" label={t('purchases.fields.paymentMethod')}>
                    <Select allowClear options={PAYMENT_METHODS.map((m) => ({ value: m, label: t(`purchases.paymentMethods.${m}`) }))} />
                  </Form.Item>
                </Col>
                <Col {...third}>
                  <Form.Item
                    name="stampDuty"
                    label={t('purchases.fields.stampDuty')}
                    extra={editable ? t('purchases.stampDutyHelp') : undefined}
                    rules={[decimalRule(t, { min: 0, maxDecimals: 2 })]}
                  >
                    <DecimalInput />
                  </Form.Item>
                </Col>
              </>
            )}
            <Col {...third}>
              <Form.Item name="globalDiscountPct" label={t('documents.fields.globalDiscountPct')} rules={[decimalRule(t, { min: 0, max: 100, maxDecimals: 2 })]}>
                <DecimalInput suffix="%" />
              </Form.Item>
            </Col>

            {docType === 'RECEIPT' && detail?.sourceDocumentId !== undefined && (
              <Col {...third}>
                <Form.Item label={t('purchases.fields.fromOrder')}>
                  <Link to={purchasePath('ORDER', detail.sourceDocumentId)}>{detail.sourceDocumentNumber}</Link>
                </Form.Item>
              </Col>
            )}
            {detail?.invoicedBy !== undefined && (
              <Col {...third}>
                <Form.Item label={t('purchases.fields.invoicedBy')}>
                  <Link to={purchasePath('INVOICE', detail.invoicedBy.id)}>{detail.invoicedBy.number ?? t('documents.noNumber')}</Link>
                </Form.Item>
              </Col>
            )}

            {docType === 'CREDIT_NOTE' && (
              <>
                <Col {...third}>
                  <Form.Item name="sourceDocumentId" label={t('purchases.fields.creditedInvoice')} rules={[{ required: true, message: t('validation.required') }]}>
                    <Select
                      options={invoiceOptions}
                      placeholder={header.supplierId === undefined ? t('purchases.chooseSupplierFirst') : undefined}
                      loading={invoicesToCredit.isFetching}
                    />
                  </Form.Item>
                </Col>
                <Col {...third}>
                  <Form.Item name="returnsGoods" label={t('purchases.fields.creditKind')}>
                    <Radio.Group>
                      <Radio value>{t('purchases.creditKind.returnsGoods')}</Radio>
                      <Radio value={false}>{t('purchases.creditKind.financial')}</Radio>
                    </Radio.Group>
                  </Form.Item>
                </Col>
              </>
            )}

            {docType === 'INVOICE' && (
              <Col xs={24}>
                <Form.Item label={t('purchases.invoiceMode.label')}>
                  <Radio.Group value={mode} onChange={(event) => switchInvoiceMode(event.target.value as 'receipts' | 'direct')}>
                    <Radio value="receipts">{t('purchases.invoiceMode.fromReceipts')}</Radio>
                    <Radio value="direct">{t('purchases.invoiceMode.direct')}</Radio>
                  </Radio.Group>
                </Form.Item>
                {fromReceipts && (
                  <Form.Item
                    name="receiptIds"
                    label={t('purchases.fields.receipts')}
                    extra={editable ? t('purchases.receiptsHelp') : undefined}
                  >
                    <Select
                      mode="multiple"
                      options={receiptOptions}
                      loading={receiptsToInvoice.isFetching}
                      placeholder={header.supplierId === undefined ? t('purchases.chooseSupplierFirst') : t('purchases.chooseReceipts')}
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

      {/* ---------- lines ---------- */}
      <Card size="small" title={t('documents.lines.title')}>
        <Flex vertical gap={12}>
          {canScan && (
            <ScanField
              ref={scan}
              onProduct={async (result) => {
                // default price of a NEW line: the last purchase price (this supplier first); +1 keeps the line's price
                const price = await lastPurchasePrice(result.productId, result.packaging?.id ?? null, header.supplierId)
                editor.setLines((prev) => addScanned(prev, result, price).lines)
              }}
            />
          )}
          {fromReceipts && editable && lines.length === 0 && (
            <Typography.Text type="secondary">{t('purchases.receiptLinesAfterSave')}</Typography.Text>
          )}
          <LinesTable
            lines={lines}
            products={products}
            editable={linesEditable}
            options={{ lots: movesStock ? 'typed' : 'none', packaging: true, prices: true }}
            lineTotals={lineTotals}
            currency={currency}
            errors={editor.errors.lines}
            onChange={editor.updateLine}
            onRemove={editor.removeLine}
            extraColumns={extraColumns}
            onLastEnter={() => scan.current?.focus()}
          />
        </Flex>
      </Card>

      {/* ---------- landed costs + totals ---------- */}
      <Flex wrap gap={16} align="start" justify="space-between">
        <div style={{ flex: '1 1 480px' }}>
          {movesStock && docType !== 'CREDIT_NOTE' && (detail?.landedCosts.length ?? 0) + (editable ? 1 : 0) > 0 && (
            <LandedCostsPanel
              documentId={detail?.id ?? null}
              costs={detail?.landedCosts ?? []}
              editable={editable && hasPermission('purchases.create')}
              dirty={editor.dirty}
              currency={currency}
              onDetail={editor.showDetail}
              onError={editor.showError}
            />
          )}
        </div>
        <TotalsPanel
          totals={totals}
          currency={currency}
          showStamp={docType === 'INVOICE'}
          preview={!showServer}
          extra={
            detail !== undefined && detail.totals.landedCostTotal > 0 ? (
              <Typography.Text type="secondary" data-total="landedCostTotal">
                {t('purchases.landed.total', { amount: formatPrice(detail.totals.landedCostTotal) })}
              </Typography.Text>
            ) : null
          }
        />
      </Flex>

      <ValidatedInfo detail={detail} />
    </Flex>
  )
}

/** Who validated / cancelled, when. */
function ValidatedInfo({ detail }: { detail: PurchaseDetail | undefined }) {
  const { t } = useTranslation()
  if (detail === undefined || detail.validatedAt === undefined) return null
  return (
    <Typography.Text type="secondary">
      {t('documents.validatedAt', { date: formatDate(detail.validatedAt.slice(0, 10)) })}
      {detail.dueDate !== undefined ? ` · ${t('documents.dueDateValue', { date: formatDate(detail.dueDate) })}` : ''}
    </Typography.Text>
  )
}
