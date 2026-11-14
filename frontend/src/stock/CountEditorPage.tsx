/**
 * Stock > Inventaires: the editor of one inventory count of a depot, built from the document blocks.
 *  - INITIAL (stock initial): counted quantity + unit cost per base unit (needs masterdata.cost.view);
 *  - COUNT (inventaire): counted quantity; after validation the expected (system) quantity and the difference.
 * Quantities are in the BASE unit (no packaging). Tracked products: lot + expiry typed. No cancel: a wrong count is
 * corrected by a new count (BLUEPRINT Group 5).
 */
import { Alert, Card, Col, Flex, Form, Input, Radio, Result, Row, Skeleton, Typography } from 'antd'
import { useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, Navigate, useNavigate, useParams } from 'react-router'
import { useSession } from '../auth/session'
import { DecimalInput } from '../components/DecimalInput'
import { LIMITS, maxLength } from '../crud/rules'
import { DocumentActionBar } from '../documents/DocumentActionBar'
import { DocumentStatusTag } from '../documents/DocumentStatusTag'
import { addScanned, newLineKey } from '../documents/editorLines'
import { dateItem, todayText } from '../documents/dates'
import { DateInput, DepotSelect } from '../documents/fields'
import { LinesTable } from '../documents/LinesTable'
import { useProductInfos } from '../documents/productLookup'
import { ScanField, type ScanFieldHandle } from '../documents/ScanField'
import type { EditorLine } from '../documents/types'
import { useDocumentEditor } from '../documents/useDocumentEditor'
import { formatPrice, formatQuantity } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import { COUNT_DETAIL_KEY, stockApi, STOCK_KEY } from './api'
import type { CountDetail, CountKind, CountRequest } from './types'

interface CountHeader {
  kind: CountKind
  depotId?: number
  docDate: string | null
  notes: string | null
}

const HEADER_FIELDS = ['kind', 'depotId', 'docDate', 'notes'] as const
const third = { xs: 24, md: 8 } as const

export default function CountEditorPage() {
  const { id } = useParams()
  const numericId = id === undefined || id === 'new' ? null : Number(id)
  if (numericId !== null && !Number.isInteger(numericId)) return <Navigate to="/app/stock/counts" replace />
  return <CountEditor id={numericId} />
}

function fromDetail(detail: CountDetail) {
  return {
    header: { kind: detail.kind, depotId: detail.depotId, docDate: detail.docDate, notes: detail.notes },
    lines: detail.lines.map(
      (line): EditorLine => ({
        key: newLineKey(),
        id: line.id,
        productId: line.productId,
        productCode: line.productCode,
        description: line.productName,
        packagingId: null,
        lotNumber: line.lotNumber ?? null,
        expiryDate: line.expiryDate ?? null,
        lotId: line.lotId ?? null,
        quantity: line.countedQty,
        unitPriceHt: null,
        discountPct: null,
        taxRatePct: null,
        sourceLineId: null,
        fromSource: false,
        unitCost: line.unitCost ?? null,
        reason: line.reason ?? null,
      }),
    ),
  }
}

function toRequest(header: CountHeader, lines: readonly EditorLine[]): CountRequest {
  const text = (value: string | null | undefined) => (value === undefined || value === null || value.trim() === '' ? null : value.trim())
  return {
    kind: header.kind,
    depotId: header.depotId as number,
    docDate: header.docDate,
    notes: text(header.notes),
    lines: lines.map((line) => ({
      productId: line.productId,
      lotNumber: line.lotNumber,
      expiryDate: line.expiryDate,
      countedQty: line.quantity as number,
      unitCost: header.kind === 'INITIAL' ? (line.unitCost ?? null) : null,
      reason: text(line.reason),
    })),
  }
}

function CountEditor({ id }: { id: number | null }) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { me, hasPermission } = useSession()
  const scan = useRef<ScanFieldHandle>(null)
  const canCost = hasPermission('masterdata.cost.view')
  const editor = useDocumentEditor<CountDetail, CountHeader, CountRequest>({
    id,
    queryKey: COUNT_DETAIL_KEY,
    invalidateKeys: [STOCK_KEY],
    load: stockApi.counts.get,
    create: stockApi.counts.create,
    update: stockApi.counts.update,
    remove: stockApi.counts.remove,
    validate: stockApi.counts.validate,
    idOf: (detail) => detail.id,
    fromDetail,
    initial: () => ({ header: { kind: 'COUNT', depotId: me.depots[0]?.id, docDate: todayText(), notes: null }, lines: [] }),
    toRequest,
    headerFields: HEADER_FIELDS,
    onCreated: (detail) => void navigate(`/app/stock/counts/${detail.id}`, { replace: true }),
    onDeleted: () => void navigate('/app/stock/counts'),
  })
  const { detail, header, lines } = editor
  const products = useProductInfos(lines.map((line) => line.productId))
  const serverLines = new Map((detail?.lines ?? []).map((line) => [line.id, line]))

  const status = detail?.status ?? null
  const draft = status === null || status === 'DRAFT'
  const initial = header.kind === 'INITIAL'
  // an opening stock types costs: masterdata.cost.view too (the backend refuses it otherwise)
  const canChange = hasPermission('stock.count') && (!initial || canCost)
  const editable = draft && canChange
  const validated = status === 'VALIDATED'

  if (editor.loading) return <Skeleton active paragraph={{ rows: 10 }} />
  if (editor.loadError) {
    return <Result status="warning" title={errorMessage(t, editor.loadError)} extra={<Link to="/app/stock/counts">{t('documents.backToList')}</Link>} />
  }

  const extraColumns = [
    ...(initial && (canCost || editable)
      ? [
          {
            key: 'unitCost',
            title: t('stock.counts.unitCost'),
            width: 140,
            render: (_v: unknown, line: EditorLine, index: number) =>
              editable ? (
                <DecimalInput
                  data-nav
                  aria-label={t('documents.lines.inputLabel', { field: t('stock.counts.unitCost'), line: index + 1 })}
                  value={line.unitCost ?? null}
                  onChange={(value) => editor.updateLine(index, { unitCost: value })}
                />
              ) : (
                formatPrice(line.unitCost)
              ),
          },
        ]
      : []),
    ...(validated && !initial
      ? [
          {
            key: 'expected',
            title: t('stock.counts.expected'),
            render: (_v: unknown, line: EditorLine) => formatQuantity(serverLines.get(line.id ?? -1)?.expectedQty),
          },
          {
            key: 'difference',
            title: t('stock.counts.difference'),
            render: (_v: unknown, line: EditorLine) => {
              const diff = serverLines.get(line.id ?? -1)?.difference ?? 0
              return (
                <Typography.Text type={diff < 0 ? 'danger' : diff > 0 ? 'success' : undefined} data-difference={line.productCode}>
                  {diff > 0 ? '+' : ''}
                  {formatQuantity(diff)}
                </Typography.Text>
              )
            },
          },
        ]
      : []),
    {
      key: 'reason',
      title: t('stock.counts.reason'),
      render: (_v: unknown, line: EditorLine, index: number) =>
        editable ? (
          <Input
            aria-label={t('documents.lines.inputLabel', { field: t('stock.counts.reason'), line: index + 1 })}
            value={line.reason ?? ''}
            maxLength={LIMITS.TEXT}
            onChange={(event) => editor.updateLine(index, { reason: event.target.value })}
          />
        ) : (
          (line.reason ?? '')
        ),
    },
  ]

  return (
    <Flex vertical gap={16}>
      <Flex wrap gap={12} align="center" justify="space-between">
        <Flex gap={8} align="center">
          <Typography.Title level={3} style={{ margin: 0 }}>
            {t(`stock.counts.kinds.${header.kind}`)}{' '}
            <span data-testid="document-number">{detail?.number ?? (status === null ? t('documents.newDraft') : t('documents.noNumber'))}</span>
          </Typography.Title>
          {status !== null && <DocumentStatusTag status={status} />}
        </Flex>
        <DocumentActionBar
          status={status}
          dirty={editor.dirty}
          busy={editor.busy}
          permissions={{ edit: canChange, validate: canChange, cancel: false }}
          currency="DZD"
          onSave={async () => (await editor.save()) !== null}
          prepareValidate={async () => {
            const saved = editor.dirty || detail === undefined ? await editor.save() : detail
            return saved === null ? null : {}
          }}
          onValidate={async () => (await editor.validate())?.number ?? null}
          onCancel={async () => false}
          onDelete={editor.remove}
        />
      </Flex>
      {editor.errors.alert !== null && <Alert type="error" showIcon title={editor.errors.alert} />}
      {draft && initial && !canCost && <Alert type="warning" showIcon title={t('stock.counts.initialNeedsCost')} />}

      <Card size="small">
        <Form<CountHeader> {...editor.formProps} layout="vertical" disabled={!editable} initialValues={header}>
          <Row gutter={16}>
            <Col {...third}>
              <Form.Item name="kind" label={t('stock.counts.kind')}>
                <Radio.Group>
                  <Radio value="COUNT">{t('stock.counts.kinds.COUNT')}</Radio>
                  <Radio value="INITIAL" disabled={!canCost}>
                    {t('stock.counts.kinds.INITIAL')}
                  </Radio>
                </Radio.Group>
              </Form.Item>
            </Col>
            <Col {...third}>
              <Form.Item name="depotId" label={t('documents.fields.depot')} rules={[{ required: true, message: t('validation.required') }]}>
                <DepotSelect currentLabel={detail?.depotCode} />
              </Form.Item>
            </Col>
            <Col {...third}>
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
        <Typography.Text type="secondary">{t(initial ? 'stock.counts.initialHelp' : 'stock.counts.countHelp')}</Typography.Text>
      </Card>

      <Card size="small" title={t('documents.lines.title')}>
        <Flex vertical gap={12}>
          {editable && <ScanField ref={scan} onProduct={(result) => editor.setLines((prev) => addScanned(prev, { ...result, packaging: null }, null).lines)} />}
          <LinesTable
            lines={lines}
            products={products}
            editable={editable}
            options={{ prices: false, packaging: false, lots: 'typed', quantityLabel: t('stock.counts.counted') }}
            currency="DZD"
            errors={editor.errors.lines}
            onChange={editor.updateLine}
            onRemove={editor.removeLine}
            extraColumns={extraColumns}
            onLastEnter={() => scan.current?.focus()}
          />
        </Flex>
      </Card>
    </Flex>
  )
}
