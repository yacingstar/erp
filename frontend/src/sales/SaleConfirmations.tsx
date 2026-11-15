/**
 * The dialogs for the server's answers that need the user (report 17 / 19), shared by the sales editor and the
 * counter screen:
 *
 *  - BELOW_COST_CONFIRMATION_REQUIRED (user with masterdata.cost.view): table of the lines (net price, cost, margin);
 *    "Valider quand même" → the request is sent again with acceptBelowCost: true;
 *  - BELOW_COST_NOT_ALLOWED: the products only (never the cost), no way through;
 *  - CREDIT_LIMIT_CONFIRMATION_REQUIRED (user with sales.credit_override): the numbers; "Valider quand même" → sent
 *    again with acceptCreditLimitOverride: true;
 *  - CREDIT_LIMIT_EXCEEDED: the numbers, no override button.
 *
 * Use: `const confirmations = useSaleConfirmations()`, render `confirmations.dialog`, and
 * `await sendWithConfirmations(send, confirmations.ask)`: it sends, and after each confirmation sends again with the
 * flags gathered so far (a document may need both: below cost, then credit limit).
 */
import { Button, Descriptions, Modal, Table, Typography } from 'antd'
import { useRef, useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { ApiError } from '../api/client'
import { formatMoney, formatPrice } from '../format/number'
import type { BelowCostLine, CreditLimitDetails, SalesConfirmations } from './types'

const CONFIRMABLE = {
  BELOW_COST_CONFIRMATION_REQUIRED: { acceptBelowCost: true },
  CREDIT_LIMIT_CONFIRMATION_REQUIRED: { acceptCreditLimitOverride: true },
} as const satisfies Record<string, SalesConfirmations>

const REFUSALS = ['BELOW_COST_NOT_ALLOWED', 'CREDIT_LIMIT_EXCEEDED'] as const

/** The codes this module shows in a dialog (the others go to the line / field / alert as usual). */
export function isConfirmationError(error: unknown): error is ApiError {
  return error instanceof ApiError && (error.code in CONFIRMABLE || (REFUSALS as readonly string[]).includes(error.code))
}

type Ask = (error: ApiError) => Promise<SalesConfirmations | null>

/**
 * Sends `send(flags)`; when the server asks for a confirmation and the user gives it, sends again with the flag
 * added. Returns the answer, or null when the user stopped (or was refused). Other errors are thrown.
 */
export async function sendWithConfirmations<T>(
  send: (flags: SalesConfirmations) => Promise<T | null>,
  ask: Ask,
  intercepted: { current: ApiError | null },
): Promise<T | null> {
  let flags: SalesConfirmations = {}
  for (let round = 0; round < 3; round++) {
    intercepted.current = null
    const answer = await send(flags)
    if (answer !== null) return answer
    const error = intercepted.current as ApiError | null
    if (error === null) return null // another error: already shown by the caller
    const extra = await ask(error)
    if (extra === null) return null
    flags = { ...flags, ...extra }
  }
  return null
}

interface Pending {
  error: ApiError
  resolve: (flags: SalesConfirmations | null) => void
}

export function useSaleConfirmations(options: { currency?: string; describe?: (productId: number) => string | undefined } = {}): {
  ask: Ask
  dialog: ReactNode
  /** a dialog is shown (the counter screen ignores its own shortcuts meanwhile) */
  open: boolean
} {
  const { t } = useTranslation()
  const [pending, setPending] = useState<Pending | null>(null)
  const pendingRef = useRef<Pending | null>(null)
  const currency = options.currency ?? 'DZD'

  const ask: Ask = (error) =>
    new Promise((resolve) => {
      const next = { error, resolve }
      pendingRef.current = next
      setPending(next)
    })

  function close(flags: SalesConfirmations | null) {
    const current = pendingRef.current
    pendingRef.current = null
    setPending(null)
    current?.resolve(flags)
  }

  const code = pending?.error.code
  const details = pending?.error.details ?? {}
  const confirmable = code !== undefined && code in CONFIRMABLE
  const money = (value: unknown) => formatMoney(value as number, currency)

  let content: ReactNode = null
  if (code === 'BELOW_COST_CONFIRMATION_REQUIRED') {
    const lines = (details.lines as BelowCostLine[] | undefined) ?? []
    content = (
      <>
        <Typography.Paragraph>{t('sales.confirm.belowCostText')}</Typography.Paragraph>
        <Table<BelowCostLine>
          size="small"
          pagination={false}
          rowKey={(line) => `${line.lineNo ?? ''}:${line.productId}`}
          dataSource={lines}
          columns={[
            { key: 'line', title: '#', render: (_v, line) => line.lineNo },
            {
              key: 'product',
              title: t('documents.lines.product'),
              render: (_v, line) => `${line.productCode} ${options.describe?.(line.productId) ?? ''}`.trim(),
            },
            { key: 'net', title: t('sales.confirm.netUnitPrice'), align: 'end', render: (_v, line) => formatPrice(line.netUnitPriceHt) },
            { key: 'cost', title: t('sales.confirm.unitCost'), align: 'end', render: (_v, line) => formatPrice(line.unitCost) },
            {
              key: 'margin',
              title: t('sales.confirm.marginPerUnit'),
              align: 'end',
              render: (_v, line) => <Typography.Text type="danger">{formatPrice(line.marginPerUnit)}</Typography.Text>,
            },
          ]}
        />
      </>
    )
  } else if (code === 'BELOW_COST_NOT_ALLOWED') {
    const products = (details.products as { productId: number; productCode: string }[] | undefined) ?? []
    content = (
      <>
        <Typography.Paragraph>{t('sales.confirm.belowCostRefusedText')}</Typography.Paragraph>
        <ul data-testid="below-cost-products">
          {products.map((p) => (
            <li key={p.productId}>{`${p.productCode} ${options.describe?.(p.productId) ?? ''}`.trim()}</li>
          ))}
        </ul>
      </>
    )
  } else if (code === 'CREDIT_LIMIT_CONFIRMATION_REQUIRED' || code === 'CREDIT_LIMIT_EXCEEDED') {
    const d = details as unknown as CreditLimitDetails
    content = (
      <>
        <Typography.Paragraph>
          {t(code === 'CREDIT_LIMIT_EXCEEDED' ? 'sales.confirm.creditRefusedText' : 'sales.confirm.creditText')}
        </Typography.Paragraph>
        <Descriptions size="small" column={1} bordered>
          <Descriptions.Item label={t('sales.exposure.balance')}>
            <span data-credit="balance">{money(d.balance)}</span>
          </Descriptions.Item>
          <Descriptions.Item label={t('sales.exposure.openDeliveries')}>
            <span data-credit="openDeliveries">{money(d.openDeliveries)}</span>
          </Descriptions.Item>
          <Descriptions.Item label={t('sales.confirm.thisDocument')}>
            <span data-credit="document">{money(d.document)}</span>
          </Descriptions.Item>
          <Descriptions.Item label={t('sales.confirm.exposure')}>
            <strong data-credit="exposure">{money(d.exposure)}</strong>
          </Descriptions.Item>
          <Descriptions.Item label={t('sales.exposure.creditLimit')}>
            <span data-credit="creditLimit">{money(d.creditLimit)}</span>
          </Descriptions.Item>
          <Descriptions.Item label={t('sales.confirm.excess')}>
            <Typography.Text type="danger" strong data-credit="excess">
              {money(d.excess)}
            </Typography.Text>
          </Descriptions.Item>
        </Descriptions>
      </>
    )
  }

  const title =
    code === undefined
      ? ''
      : code.startsWith('BELOW_COST')
        ? t(confirmable ? 'sales.confirm.belowCostTitle' : 'sales.confirm.belowCostRefusedTitle')
        : t(confirmable ? 'sales.confirm.creditTitle' : 'sales.confirm.creditRefusedTitle')

  const dialog = (
    <Modal
      open={pending !== null}
      title={title}
      width={640}
      onCancel={() => close(null)}
      destroyOnHidden
      footer={
        confirmable
          ? [
              <Button key="cancel" onClick={() => close(null)}>
                {t('common.cancel')}
              </Button>,
              <Button
                key="force"
                type="primary"
                danger
                onClick={() => close(CONFIRMABLE[code as keyof typeof CONFIRMABLE])}
              >
                {t('sales.confirm.validateAnyway')}
              </Button>,
            ]
          : [
              <Button key="close" type="primary" onClick={() => close(null)}>
                {t('common.close')}
              </Button>,
            ]
      }
    >
      {content}
    </Modal>
  )

  return { ask, dialog, open: pending !== null }
}
