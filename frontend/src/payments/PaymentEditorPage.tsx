/**
 * Paiements > Encaissement / Décaissement: ONE payment. URL /app/payments/{receipts|disbursements}/{id|new}
 * (new: `?partnerId=&invoiceId=` prefills the partner, the amount = what remains on the invoice and its allocation:
 * the "Encaisser" / "Payer" button of an invoice).
 *
 *  - draft: partner, date, method, amount, account (filtered by the method), cheque / traite fields (number, bank,
 *    due date, drawer), notes, and the allocation table (open invoices + opening balance, "Répartir
 *    automatiquement", the rest = an advance); Enregistrer / Valider / Supprimer;
 *  - validated: read only; its allocations (Désaffecter), its free advance can be allocated later; Annuler (reason,
 *    payments.cancel); the receipt prints in FR / AR / bilingual.
 */
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, App, Button, Card, Col, Descriptions, Flex, Form, Input, Result, Row, Segmented, Select, Skeleton, Table, Tag, Typography } from 'antd'
import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, Navigate, useNavigate, useParams, useSearchParams } from 'react-router'
import { useSession } from '../auth/session'
import { DecimalInput } from '../components/DecimalInput'
import { applyServerError } from '../crud/formErrors'
import { decimalRule, LIMITS, maxLength, required } from '../crud/rules'
import { dateItem, todayText } from '../documents/dates'
import { DocumentStatusTag } from '../documents/DocumentStatusTag'
import { CustomerSelect, DateInput, SupplierSelect } from '../documents/fields'
import { PrintMenu } from '../documents/PrintMenu'
import { useLeaveGuard } from '../documents/useLeaveGuard'
import { formatDate, formatDateTime } from '../format/date'
import { formatMoney } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import { useSalesSettings } from '../sales/api'
import { kindsFor, useAccountOptions } from './accountOptions'
import { headerOf, toPaymentRequest, type PaymentHeader } from './paymentLogic'
import { itemKey, summarize, toAllocationRequests, valuesOfAllocations, type AllocationValues } from './allocation'
import { AllocationTable } from './AllocationTable'
import { askReload, isStaleVersion } from '../api/staleVersion'
import { DIRECTION_OF_KIND, isRefundOf, PAYMENTS_KEY, paymentPath, paymentsApi, REFUND_PARTNER_OF_KIND, refundPath, statementPath, TREASURY_KEY, writePermission } from './api'
import { InstrumentStatusTag } from './InstrumentStatusTag'
import { ReasonModal } from './ReasonModal'
import { isInstrumentMethod, PAYMENT_METHOD_CODES, type Direction, type PartnerType, type PaymentDetail, type PaymentMethodCode } from './types'
import { codeAndName, systemName } from '../i18n/systemLabels'

const half = { xs: 24, md: 12 } as const


export default function PaymentEditorPage() {
  const { kind, id } = useParams()
  const direction = DIRECTION_OF_KIND[kind ?? '']
  const numericId = id === undefined || id === 'new' ? null : Number(id)
  if (direction === undefined || (numericId !== null && !Number.isInteger(numericId))) {
    return <Navigate to="/app/payments/receipts" replace />
  }
  return (
    <PaymentEditor
      key={`${kind}-${numericId ?? 'new'}`}
      direction={direction}
      id={numericId}
      refundPartner={REFUND_PARTNER_OF_KIND[kind ?? '']}
    />
  )
}

function PaymentEditor({ direction, id, refundPartner }: { direction: Direction; id: number | null; refundPartner?: PartnerType }) {
  const { t } = useTranslation()
  const { message, modal } = App.useApp()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [params] = useSearchParams()
  const { me, hasPermission } = useSession()
  const settings = useSalesSettings()
  const [form] = Form.useForm<PaymentHeader>()
  const currency = me.currentCompany?.currency ?? 'DZD'
  const isIn = direction === 'IN'
  const canWrite = hasPermission(writePermission(direction))

  const query = useQuery({
    queryKey: [...PAYMENTS_KEY, 'detail', id],
    queryFn: ({ signal }) => paymentsApi.get(id as number, signal),
    enabled: id !== null,
    gcTime: 0,
  })
  const detail = query.data
  // the partner: the loaded payment's, else the URL's (a refund kind), else CUSTOMER for IN / SUPPLIER for OUT
  const partnerType: PartnerType = detail?.partner.type ?? refundPartner ?? (isIn ? 'CUSTOMER' : 'SUPPLIER')
  const refund = isRefundOf(direction, partnerType)
  const customerPartner = partnerType === 'CUSTOMER'
  const partnerField = customerPartner ? 'customerId' : 'supplierId'
  const status = detail?.status ?? null
  const draft = status === null || status === 'DRAFT'
  const editable = draft && canWrite

  const [allocations, setAllocations] = useState<AllocationValues>({})
  const [dirty, setDirty] = useState(false)
  const [busy, setBusy] = useState(false)
  const [alert, setAlert] = useState<string | null>(null)
  const [cancelOpen, setCancelOpen] = useState(false)
  const [applied, setApplied] = useState<PaymentDetail | 'new' | null>(null)
  const guard = useLeaveGuard(dirty)

  // ---------- the version on screen (loaded once per version; like useDocumentEditor) ----------
  const prefillPartner = Number(params.get('partnerId')) || undefined
  const prefillInvoice = Number(params.get('invoiceId')) || undefined
  const [prefillDone, setPrefillDone] = useState(prefillInvoice === undefined)
  const source = id === null ? 'new' : detail
  if (source !== undefined && source !== applied) {
    setApplied(source)
    setAllocations(source === 'new' ? {} : valuesOfAllocations(source.allocations))
    setDirty(false)
  }
  useEffect(() => {
    if (applied === null) return
    form.resetFields()
    form.setFieldsValue(
      applied === 'new'
        ? { [partnerField]: prefillPartner, paymentDate: todayText(), method: 'CASH', amount: null }
        : headerOf(applied),
    )
  }, [applied, form, partnerField, prefillPartner])

  const partnerId = Form.useWatch(partnerField, form) as number | undefined
  const method = (Form.useWatch('method', form) as PaymentMethodCode | undefined) ?? detail?.method
  const amount = (Form.useWatch('amount', form) as number | null | undefined) ?? null
  const accountId = Form.useWatch('treasuryAccountId', form) as number | null | undefined

  const openItems = useQuery({
    queryKey: [...PAYMENTS_KEY, refund ? 'refund-items' : 'open-items', partnerType, partnerId],
    queryFn: ({ signal }) =>
      refund ? paymentsApi.refundItems(partnerType, partnerId as number, signal) : paymentsApi.openItems(partnerType, partnerId as number, signal),
    enabled: partnerId !== undefined && (draft || (!refund && detail?.counts === true && detail.unallocated > 0)),
  })
  const items = openItems.data?.items ?? []

  // "Encaisser" from an invoice: amount = its remaining, allocated to it (decided while rendering, once)
  const [prefillAmount, setPrefillAmount] = useState<number | null>(null)
  if (!prefillDone && openItems.data !== undefined) {
    setPrefillDone(true)
    const item = openItems.data.items.find((i) => i.type === 'INVOICE' && i.id === prefillInvoice)
    if (item !== undefined) {
      // prefilled by « Encaisser » / « Payer »: not "unsaved work" until the user changes something (report 21)
      setPrefillAmount(item.remaining)
      setAllocations({ [itemKey(item)]: item.remaining })
    }
  }
  useEffect(() => {
    if (prefillAmount !== null) form.setFieldsValue({ amount: prefillAmount })
  }, [prefillAmount, form])

  // ---------- accounts fitting the method ----------
  const accounts = useAccountOptions()
  const kinds = kindsFor(method, direction)
  const accountOptions = accounts.options.filter((o) => kinds.includes(o.kind))
  useEffect(() => {
    if (!editable || kinds.length === 0) return
    const current = form.getFieldValue('treasuryAccountId') as number | null | undefined
    if (current !== null && current !== undefined && accountOptions.some((o) => o.value === current)) return
    // only one account fits: chosen for the user; else none until he picks one
    form.setFieldValue('treasuryAccountId', accountOptions.length === 1 && method !== 'CHEQUE' && method !== 'TRAITE' ? accountOptions[0].value : null)
  }, [editable, method, accountOptions.length]) // eslint-disable-line react-hooks/exhaustive-deps

  function refresh() {
    void queryClient.invalidateQueries({ queryKey: PAYMENTS_KEY })
    void queryClient.invalidateQueries({ queryKey: TREASURY_KEY })
    void queryClient.invalidateQueries({ queryKey: ['sales'] })
    void queryClient.invalidateQueries({ queryKey: ['purchases'] })
  }

  function show(saved: PaymentDetail) {
    queryClient.setQueryData([...PAYMENTS_KEY, 'detail', saved.id], saved)
    refresh()
  }

  function fail(error: unknown) {
    setAlert(applyServerError(form, t, error) ?? errorMessage(t, error))
  }

  // ---------- actions ----------
  async function save(): Promise<PaymentDetail | null> {
    try {
      await form.validateFields()
    } catch {
      return null
    }
    const summary = summarize(items, amount, allocations)
    if (summary.exceedsPayment || summary.rowErrors.length > 0) {
      setAlert(t(summary.exceedsPayment ? 'payments.allocations.exceedsPayment' : 'payments.allocations.exceedsRemaining'))
      return null
    }
    const body = toPaymentRequest(direction, form.getFieldsValue(true) as PaymentHeader, toAllocationRequests(items, allocations), partnerType)
    setBusy(true)
    setAlert(null)
    try {
      // PUT: with the version of the loaded draft (V22, 409 STALE_VERSION if someone saved it meanwhile)
      const saved = id === null ? await paymentsApi.create(body) : await paymentsApi.update(id, { ...body, version: detail?.version })
      setDirty(false)
      show(saved)
      void message.success(t('documents.actions.saved'))
      if (id === null) {
        guard.allowNextNavigation()
        void navigate(refund ? refundPath(partnerType, saved.id) : paymentPath(direction, saved.id), { replace: true })
      }
      return saved
    } catch (error) {
      if (isStaleVersion(error)) {
        askReload(modal, t, () => {
          // apply the server's version even when it equals the cached one (same object: no re-render by itself)
          void query.refetch().then((result) => {
            const fresh = result.data
            if (fresh === undefined) return
            form.resetFields()
            form.setFieldsValue(headerOf(fresh))
            setAllocations(valuesOfAllocations(fresh.allocations))
            setDirty(false)
            setAlert(null)
          })
        })
      } else fail(error)
      return null
    } finally {
      setBusy(false)
    }
  }

  async function startValidate() {
    const saved = dirty || detail === undefined ? await save() : detail
    if (saved === null) return
    modal.confirm({
      title: t('payments.actions.validateTitle'),
      content: t('payments.actions.validateText', {
        amount: formatMoney(saved.amount, saved.currency),
        partner: systemName('customer', saved.partner.name),
        advance: formatMoney(saved.unallocated, saved.currency),
      }),
      okText: t('documents.actions.validate'),
      cancelText: t('common.cancel'),
      onOk: async () => {
        setBusy(true)
        try {
          const validated = await paymentsApi.validate(saved.id)
          show(validated)
          setApplied(null) // reapply the validated version
          modal.success({ title: t('documents.actions.validatedTitle'), content: t('documents.actions.validatedText', { number: validated.number }) })
          if (id === null) void navigate(refund ? refundPath(partnerType, validated.id) : paymentPath(direction, validated.id), { replace: true })
        } catch (error) {
          fail(error)
        } finally {
          setBusy(false)
        }
      },
    })
  }

  function askDelete() {
    modal.confirm({
      title: t('documents.actions.deleteTitle'),
      content: t('documents.actions.deleteText'),
      okText: t('documents.actions.delete'),
      okButtonProps: { danger: true },
      cancelText: t('common.cancel'),
      onOk: async () => {
        try {
          await paymentsApi.remove(id as number)
          refresh()
          setDirty(false)
          guard.allowNextNavigation()
          void navigate(`/app/payments/${isIn ? 'receipts' : 'disbursements'}`)
        } catch (error) {
          fail(error)
        }
      },
    })
  }

  async function cancel(reason: string): Promise<boolean> {
    try {
      show(await paymentsApi.cancel(id as number, reason))
      setApplied(null)
      void message.success(t('payments.actions.cancelled'))
      return true
    } catch (error) {
      void message.error(errorMessage(t, error))
      return false
    }
  }

  async function allocateAdvance() {
    const requests = toAllocationRequests(items, allocations)
    if (requests.length === 0 || detail === undefined) return
    setBusy(true)
    try {
      show(await paymentsApi.allocate(detail.id, { allocations: requests }))
      setApplied(null)
      void message.success(t('payments.actions.allocated'))
    } catch (error) {
      setAlert(errorMessage(t, error))
    } finally {
      setBusy(false)
    }
  }

  async function unallocate(allocationId: number) {
    if (detail === undefined) return
    try {
      show(await paymentsApi.unallocate(detail.id, [allocationId]))
      setApplied(null)
      void message.success(t('payments.actions.unallocated'))
    } catch (error) {
      setAlert(errorMessage(t, error))
    }
  }

  // ---------- render ----------
  if (id !== null && query.error) return <Result status="warning" title={errorMessage(t, query.error)} />
  if (id !== null && detail === undefined) return <Skeleton active paragraph={{ rows: 10 }} />

  const instrument = isInstrumentMethod(method)
  const counting = detail?.counts === true
  const bounced = detail?.instrument?.status === 'BOUNCED'
  // a refund is fully allocated (REFUND_NOT_ALLOCATED): it never has a free advance
  const freeAdvance = detail !== undefined && counting && !refund ? detail.unallocated : 0

  return (
    <Flex vertical gap={16}>
      <Flex wrap gap={12} align="center" justify="space-between">
        <Flex wrap gap={8} align="center">
          <Typography.Title level={3} style={{ margin: 0 }}>
            {t(refund ? `payments.refunds.title.${partnerType}` : isIn ? 'payments.one.IN' : 'payments.one.OUT')}{' '}
            <span data-testid="document-number">{detail?.number ?? (status === null ? t('documents.newDraft') : t('documents.noNumber'))}</span>
          </Typography.Title>
          {status !== null && <DocumentStatusTag status={status} />}
          {detail?.instrument !== undefined && status === 'VALIDATED' && <InstrumentStatusTag status={detail.instrument.status} />}
        </Flex>
        <Flex wrap gap={8}>
          {editable && (
            <Button onClick={() => void save()} loading={busy} disabled={!dirty && status !== null}>
              {t('documents.actions.saveDraft')}
            </Button>
          )}
          {editable && (
            <Button type="primary" onClick={() => void startValidate()} loading={busy}>
              {t('documents.actions.validate')}
            </Button>
          )}
          {status === 'DRAFT' && canWrite && (
            <Button danger onClick={askDelete} disabled={busy}>
              {t('documents.actions.deleteDraft')}
            </Button>
          )}
          {status === 'VALIDATED' && !bounced && hasPermission('payments.cancel') && (
            <Button danger onClick={() => setCancelOpen(true)} disabled={busy}>
              {t('documents.actions.cancel')}
            </Button>
          )}
          {detail !== undefined && (
            <PrintMenu documentPath={`/payments/payments/${detail.id}`} defaultLanguage={settings.data?.documentLanguage ?? 'FR'} />
          )}
          {detail !== undefined && (
            <Link to={statementPath(partnerType, detail.partner.id)}>
              <Button>{t('payments.statement.button')}</Button>
            </Link>
          )}
        </Flex>
      </Flex>

      {alert !== null && <Alert type="error" showIcon title={alert} closable onClose={() => setAlert(null)} />}
      {detail?.status === 'CANCELLED' && (
        <Alert type="warning" showIcon title={t('payments.cancelledInfo', { reason: detail.cancelReason ?? '' })} />
      )}
      {bounced && <Alert type="error" showIcon title={t('payments.bouncedInfo', { reason: detail?.instrument?.bounceReason ?? '' })} />}

      <Card size="small">
        <Form<PaymentHeader> form={form} layout="vertical" disabled={!editable} onValuesChange={() => setDirty(true)}>
          <Row gutter={16}>
            <Col {...half}>
              <Form.Item name={partnerField} label={t(customerPartner ? 'documents.fields.customer' : 'documents.fields.supplier')} rules={[{ required: true, message: t('validation.required') }]}>
                {customerPartner ? (
                  <CustomerSelect
                    aria-label={t('documents.fields.customer')}
                    currentLabel={detail?.partner.name}
                    onChange={() => setAllocations({})}
                  />
                ) : (
                  <SupplierSelect currentLabel={detail?.partner.name} onChange={() => setAllocations({})} />
                )}
              </Form.Item>
            </Col>
            <Col {...half}>
              <Form.Item name="paymentDate" label={t('payments.fields.date')} {...dateItem}>
                <DateInput />
              </Form.Item>
            </Col>
            <Col xs={24}>
              <Form.Item name="method" label={t('payments.fields.method')} rules={[{ required: true, message: t('validation.required') }]}>
                <Segmented<PaymentMethodCode>
                  aria-label={t('payments.fields.method')}
                  options={PAYMENT_METHOD_CODES.map((m) => ({ value: m, label: t(`payments.methods.${m}`) }))}
                />
              </Form.Item>
            </Col>
            <Col {...half}>
              <Form.Item name="amount" label={t('payments.fields.amount')} rules={[decimalRule(t, { required: true, min: 0, minExclusive: true, maxDecimals: 2 })]}>
                <DecimalInput aria-label={t('payments.fields.amount')} suffix={currency === 'DZD' ? t('money.DZD') : currency} />
              </Form.Item>
            </Col>
            {kinds.length > 0 && (
              <Col {...half}>
                <Form.Item
                  name="treasuryAccountId"
                  label={t('payments.fields.account')}
                  rules={instrument ? [] : [{ required: true, message: t('validation.required') }]}
                  extra={instrument ? t('payments.fields.accountOptionalOut') : undefined}
                >
                  <Select
                    aria-label={t('payments.fields.account')}
                    allowClear={instrument}
                    loading={accounts.loading}
                    options={
                      detail?.treasuryAccount !== undefined && !accountOptions.some((o) => o.value === detail.treasuryAccount?.id)
                        ? [{ value: detail.treasuryAccount.id, label: codeAndName('account', detail.treasuryAccount) }, ...accountOptions]
                        : accountOptions
                    }
                    notFoundContent={t('payments.fields.noAccount')}
                  />
                </Form.Item>
              </Col>
            )}
            {instrument && (
              <>
                <Col {...half}>
                  <Form.Item name="instrumentNumber" label={t('payments.fields.instrumentNumber')} rules={[required(t), maxLength(t, LIMITS.CODE)]}>
                    <Input />
                  </Form.Item>
                </Col>
                <Col {...half}>
                  <Form.Item name="instrumentBank" label={t('payments.fields.instrumentBank')} rules={[required(t), maxLength(t, LIMITS.NAME)]}>
                    <Input />
                  </Form.Item>
                </Col>
                <Col {...half}>
                  <Form.Item
                    name="instrumentDueDate"
                    label={t('payments.fields.instrumentDueDate')}
                    rules={method === 'TRAITE' ? [{ required: true, message: t('validation.required') }] : []}
                    {...dateItem}
                  >
                    <DateInput />
                  </Form.Item>
                </Col>
                <Col {...half}>
                  <Form.Item name="drawerName" label={t('payments.fields.drawerName')} rules={[maxLength(t, LIMITS.NAME)]}>
                    <Input />
                  </Form.Item>
                </Col>
              </>
            )}
            <Col xs={24}>
              <Form.Item name="notes" label={t('fields.notes')} rules={[maxLength(t, LIMITS.NOTES)]}>
                <Input.TextArea autoSize={{ minRows: 1, maxRows: 4 }} />
              </Form.Item>
            </Col>
          </Row>
        </Form>
        {detail?.instrument !== undefined && status === 'VALIDATED' && (
          <Descriptions size="small" column={{ xs: 1, md: 3 }}>
            {detail.instrument.depositedAt !== undefined && (
              <Descriptions.Item label={t('payments.instruments.depositedAt')}>{formatDateTime(detail.instrument.depositedAt)}</Descriptions.Item>
            )}
            {detail.instrument.clearedAt !== undefined && (
              <Descriptions.Item label={t('payments.instruments.clearedAt')}>{formatDateTime(detail.instrument.clearedAt)}</Descriptions.Item>
            )}
            {detail.instrument.bouncedAt !== undefined && (
              <Descriptions.Item label={t('payments.instruments.bouncedAt')}>{formatDateTime(detail.instrument.bouncedAt)}</Descriptions.Item>
            )}
          </Descriptions>
        )}
      </Card>

      {/* ---------- allocations ---------- */}
      {draft ? (
        <Card size="small">
          {partnerId === undefined ? (
            <Typography.Text type="secondary">{t('payments.allocations.choosePartner')}</Typography.Text>
          ) : (
            <AllocationTable
              items={items}
              amount={amount}
              value={allocations}
              onChange={(value) => {
                setAllocations(value)
                setDirty(true)
              }}
              currency={currency}
              disabled={!editable}
              loading={openItems.isFetching}
            />
          )}
        </Card>
      ) : (
        detail !== undefined && (
          <Card size="small" title={t('payments.allocations.done')}>
            <Flex vertical gap={12}>
              <Table
                rowKey="id"
                size="small"
                pagination={false}
                dataSource={detail.allocations}
                locale={{ emptyText: t('payments.allocations.none') }}
                columns={[
                  {
                    key: 'doc',
                    title: t('payments.allocations.document'),
                    render: (_v, a) =>
                      a.targetType === 'OPENING_BALANCE'
                        ? t('payments.allocations.openingBalance')
                        : a.targetType === 'ADVANCE'
                          ? t('payments.refunds.advanceOf', { number: a.number ?? '' })
                          : `${a.number ?? ''}${a.supplierInvoiceNumber ? ` (${a.supplierInvoiceNumber})` : ''}`,
                  },
                  { key: 'docDate', title: t('documents.fields.docDate'), render: (_v, a) => formatDate(a.docDate) },
                  { key: 'amount', title: t('payments.allocations.amount'), align: 'end', render: (_v, a) => formatMoney(a.amount, detail.currency) },
                  {
                    key: 'action',
                    render: (_v, a) =>
                      counting && canWrite && !refund ? (
                        <Button size="small" type="link" danger onClick={() => void unallocate(a.id)}>
                          {t('payments.allocations.unallocate')}
                        </Button>
                      ) : null,
                  },
                ]}
              />
              <Typography.Text>
                {t('payments.allocations.advance')}{t('common.colon')}<strong data-testid="detail-unallocated">{formatMoney(detail.unallocated, detail.currency)}</strong>
                {freeAdvance > 0 && <Tag color="orange" style={{ marginInlineStart: 8 }}>{t('payments.allocations.advanceTag')}</Tag>}
              </Typography.Text>
              {freeAdvance > 0 && canWrite && (
                <>
                  <AllocationTable
                    items={items}
                    amount={freeAdvance}
                    value={allocations}
                    onChange={setAllocations}
                    currency={detail.currency}
                    loading={openItems.isFetching}
                    restLabel={t('payments.allocations.stillFree')}
                  />
                  <Flex justify="end">
                    <Button type="primary" loading={busy} onClick={() => void allocateAdvance()} disabled={toAllocationRequests(items, allocations).length === 0}>
                      {t('payments.allocations.allocateAdvance')}
                    </Button>
                  </Flex>
                </>
              )}
            </Flex>
          </Card>
        )
      )}

      <ReasonModal
        open={cancelOpen}
        title={t('payments.actions.cancelTitle')}
        okText={t('documents.actions.cancelConfirm')}
        text={t('payments.actions.cancelText')}
        onConfirm={cancel}
        onClose={() => setCancelOpen(false)}
      />
      {accountId === undefined && null}
    </Flex>
  )
}
