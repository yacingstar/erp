/**
 * Stock > Transferts: the editor of one transfer between two depots, built from the same blocks as the purchase
 * editor (useDocumentEditor, ScanField, LinesTable, DocumentActionBar) — without prices or totals. Lines: product,
 * packaging, an EXISTING lot of the source depot (tracked products), quantity. The user needs both depots
 * (DEPOT_NOT_ACCESSIBLE otherwise). Validate = goods leave the source and enter the target at the current CMUP.
 */
import { useQueries } from '@tanstack/react-query'
import { Alert, Card, Col, Flex, Form, Input, Result, Row, Skeleton, Typography } from 'antd'
import { useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, Navigate, useNavigate, useParams } from 'react-router'
import { useSession } from '../auth/session'
import { LIMITS, maxLength } from '../crud/rules'
import { DocumentActionBar } from '../documents/DocumentActionBar'
import { DocumentStatusTag } from '../documents/DocumentStatusTag'
import { addScanned, newLineKey } from '../documents/editorLines'
import { dateItem, todayText } from '../documents/dates'
import { DateInput, DepotSelect } from '../documents/fields'
import { LinesTable } from '../documents/LinesTable'
import { needsLot, useProductInfos } from '../documents/productLookup'
import { ScanField, type ScanFieldHandle } from '../documents/ScanField'
import type { EditorLine } from '../documents/types'
import { useDocumentEditor } from '../documents/useDocumentEditor'
import { formatDate } from '../format/date'
import { formatQuantity } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import { stockApi, STOCK_KEY, TRANSFER_DETAIL_KEY } from './api'
import type { TransferDetail, TransferRequest } from './types'

interface TransferHeader {
  docDate: string | null
  fromDepotId?: number
  toDepotId?: number
  notes: string | null
}

const HEADER_FIELDS = ['docDate', 'fromDepotId', 'toDepotId', 'notes'] as const
const half = { xs: 24, md: 12, lg: 6 } as const

export default function TransferEditorPage() {
  const { id } = useParams()
  const numericId = id === undefined || id === 'new' ? null : Number(id)
  if (numericId !== null && !Number.isInteger(numericId)) return <Navigate to="/app/stock/transfers" replace />
  return <TransferEditor id={numericId} />
}

function fromDetail(detail: TransferDetail) {
  return {
    header: { docDate: detail.docDate, fromDepotId: detail.fromDepotId, toDepotId: detail.toDepotId, notes: detail.notes },
    lines: detail.lines.map(
      (line): EditorLine => ({
        key: newLineKey(),
        id: line.id,
        productId: line.productId,
        productCode: line.productCode,
        description: line.productName,
        packagingId: line.packagingId,
        lotNumber: line.lotNumber,
        expiryDate: line.expiryDate,
        lotId: line.lotId,
        quantity: line.quantity,
        unitPriceHt: null,
        discountPct: null,
        taxRatePct: null,
        sourceLineId: null,
        fromSource: false,
      }),
    ),
  }
}

function toRequest(header: TransferHeader, lines: readonly EditorLine[]): TransferRequest {
  return {
    docDate: header.docDate,
    fromDepotId: header.fromDepotId as number,
    toDepotId: header.toDepotId as number,
    notes: header.notes === null || header.notes.trim() === '' ? null : header.notes.trim(),
    lines: lines.map((line) => ({
      productId: line.productId,
      packagingId: line.packagingId,
      lotId: line.lotId,
      quantity: line.quantity as number,
    })),
  }
}

/**
 * The lots with stock of these products in one depot, by product id: one request per tracked product to
 * GET /stock/products/{id}/lots (FEFO order, earliest expiry first). An expired lot stays choosable (e.g. to move it
 * to a returns depot) but is marked.
 */
function useLotsAt(depotId: number | undefined, productIds: readonly number[], expiredLabel: string) {
  const results = useQueries({
    queries: productIds.map((productId) => ({
      queryKey: [...STOCK_KEY, 'lots-of', depotId, productId],
      queryFn: ({ signal }: { signal: AbortSignal }) => stockApi.lots(productId, depotId as number, signal),
      enabled: depotId !== undefined,
      staleTime: 15_000,
    })),
  })
  const map = new Map<number, { value: number; label: string }[]>()
  productIds.forEach((productId, i) => {
    map.set(
      productId,
      (results[i].data ?? []).map((lot) => ({
        value: lot.lotId,
        label:
          `${lot.lotNumber}${lot.expiryDate ? ` · ${formatDate(lot.expiryDate)}` : ''} (${formatQuantity(lot.quantity)})` +
          (lot.expired ? ` · ${expiredLabel}` : ''),
      })),
    )
  })
  return map
}

function TransferEditor({ id }: { id: number | null }) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { me, hasPermission } = useSession()
  const scan = useRef<ScanFieldHandle>(null)
  const editor = useDocumentEditor<TransferDetail, TransferHeader, TransferRequest>({
    id,
    queryKey: TRANSFER_DETAIL_KEY,
    invalidateKeys: [STOCK_KEY],
    load: stockApi.transfers.get,
    create: stockApi.transfers.create,
    update: stockApi.transfers.update,
    remove: stockApi.transfers.remove,
    validate: stockApi.transfers.validate,
    cancel: stockApi.transfers.cancel,
    idOf: (detail) => detail.id,
    fromDetail,
    initial: () => ({ header: { docDate: todayText(), fromDepotId: me.depots[0]?.id, notes: null }, lines: [] }),
    toRequest,
    headerFields: HEADER_FIELDS,
    onCreated: (detail) => void navigate(`/app/stock/transfers/${detail.id}`, { replace: true }),
    onDeleted: () => void navigate('/app/stock/transfers'),
  })
  const { detail, header, lines } = editor
  const products = useProductInfos(lines.map((line) => line.productId))
  const tracked = [...new Set(lines.map((l) => l.productId))].filter((productId) => needsLot(products.get(productId)))
  const lotsAt = useLotsAt(header.fromDepotId, tracked, t('stock.levels.expired'))

  const status = detail?.status ?? null
  const draft = status === null || status === 'DRAFT'
  const canChange = hasPermission('stock.transfer')
  const editable = draft && canChange

  if (editor.loading) return <Skeleton active paragraph={{ rows: 10 }} />
  if (editor.loadError) {
    return <Result status="warning" title={errorMessage(t, editor.loadError)} extra={<Link to="/app/stock/transfers">{t('documents.backToList')}</Link>} />
  }

  return (
    <Flex vertical gap={16}>
      <Flex wrap gap={12} align="center" justify="space-between">
        <Flex gap={8} align="center">
          <Typography.Title level={3} style={{ margin: 0 }}>
            {t('stock.transfers.one')}{' '}
            <span data-testid="document-number">{detail?.number ?? (status === null ? t('documents.newDraft') : t('documents.noNumber'))}</span>
          </Typography.Title>
          {status !== null && <DocumentStatusTag status={status} />}
        </Flex>
        <DocumentActionBar
          status={status}
          dirty={editor.dirty}
          busy={editor.busy}
          permissions={{ edit: canChange, validate: canChange, cancel: canChange }}
          currency="DZD"
          onSave={async () => (await editor.save()) !== null}
          prepareValidate={async () => {
            const saved = editor.dirty || detail === undefined ? await editor.save() : detail
            return saved === null ? null : {}
          }}
          onValidate={async () => (await editor.validate())?.number ?? null}
          onCancel={editor.cancel}
          onDelete={editor.remove}
        />
      </Flex>
      {detail?.cancelReason && <Alert type="error" showIcon title={t('documents.cancelledBecause', { reason: detail.cancelReason })} />}
      {editor.errors.alert !== null && <Alert type="error" showIcon title={editor.errors.alert} />}

      <Card size="small">
        <Form<TransferHeader> {...editor.formProps} layout="vertical" disabled={!editable} initialValues={header}>
          <Row gutter={16}>
            <Col {...half}>
              <Form.Item name="fromDepotId" label={t('stock.transfers.from')} rules={[{ required: true, message: t('validation.required') }]}>
                <DepotSelect currentLabel={detail?.fromDepotCode} />
              </Form.Item>
            </Col>
            <Col {...half}>
              <Form.Item
                name="toDepotId"
                label={t('stock.transfers.to')}
                dependencies={['fromDepotId']}
                rules={[
                  { required: true, message: t('validation.required') },
                  ({ getFieldValue }) => ({
                    validator: (_rule, value) =>
                      value !== undefined && value === getFieldValue('fromDepotId')
                        ? Promise.reject(new Error(t('stock.transfers.sameDepot')))
                        : Promise.resolve(),
                  }),
                ]}
              >
                <DepotSelect currentLabel={detail?.toDepotCode} />
              </Form.Item>
            </Col>
            <Col {...half}>
              <Form.Item name="docDate" label={t('documents.fields.docDate')} {...dateItem}>
                <DateInput />
              </Form.Item>
            </Col>
            <Col xs={24}>
              <Form.Item name="notes" label={t('fields.notes')} rules={[maxLength(t, LIMITS.NOTES)]}>
                <Input.TextArea autoSize={{ minRows: 1, maxRows: 4 }} />
              </Form.Item>
            </Col>
          </Row>
        </Form>
      </Card>

      <Card size="small" title={t('documents.lines.title')}>
        <Flex vertical gap={12}>
          {editable && <ScanField ref={scan} onProduct={(result) => editor.setLines((prev) => addScanned(prev, result, null).lines)} />}
          <LinesTable
            lines={lines}
            products={products}
            editable={editable}
            options={{ prices: false, lots: 'select', packaging: true }}
            currency="DZD"
            errors={editor.errors.lines}
            onChange={editor.updateLine}
            onRemove={editor.removeLine}
            lotOptions={(line) => lotsAt.get(line.productId) ?? []}
            onLastEnter={() => scan.current?.focus()}
          />
        </Flex>
      </Card>
    </Flex>
  )
}

