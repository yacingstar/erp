import { Button, Input, Select, Table, Typography, type TableColumnsType } from 'antd'
import { useRef, type KeyboardEvent, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { DecimalInput } from '../components/DecimalInput'
import { formatMoney, formatPrice, formatQuantity, formatRate } from '../format/number'
import type { ProductDetail } from '../masterdata/types'
import { needsLot } from './productLookup'
import type { EditorLine } from './types'
import { unitCode } from '../i18n/systemLabels'

export interface LinesTableOptions {
  /** packaging select (carton, palette...); default true */
  packaging?: boolean
  /** 'typed': lot number + expiry typed (receptions, counts); 'select': an existing lot (transfers); default 'none' */
  lots?: 'typed' | 'select' | 'none'
  /** unit price HT, discount %, TVA, line total; default true */
  prices?: boolean
  /** label of the quantity column (counts: "Quantité comptée") */
  quantityLabel?: string
  /**
   * false = the unit price is shown in a READ-ONLY input (sales without sales.price_override: the price of the
   * customer's level); default true
   */
  priceEditable?: boolean
  /** highest line discount % allowed (sales without sales.price_override); above it the input is red */
  maxDiscountPct?: number | null
}

export interface LinesTableProps {
  lines: readonly EditorLine[]
  /** product details by id (packagings, lot tracking), from useProductInfos */
  products: ReadonlyMap<number, ProductDetail>
  /** false = everything read only (validated document, or no permission) */
  editable: boolean
  options?: LinesTableOptions
  /** one per line: the preview while typing, or the server's line totals */
  lineTotals?: readonly (string | number)[]
  currency: string
  /** server errors by line index (documentErrors.ts) */
  errors?: Readonly<Record<number, string>>
  onChange: (index: number, patch: Partial<EditorLine>) => void
  onRemove?: (index: number) => void
  /** 'select' lot mode: the lots the user can pick for a line */
  lotOptions?: (line: EditorLine) => { value: number; label: string }[]
  /** more columns (ordered / received / remaining, unit cost...), placed before the line total */
  extraColumns?: TableColumnsType<EditorLine>
  /** Enter in the last input of the last line (the editor puts the focus back on the scan field) */
  onLastEnter?: () => void
  emptyText?: ReactNode
}

/**
 * The lines of a document, the same table for every module. Keyboard: Enter in an input moves to the next input
 * (quantity → price → discount → next line...), after the last one `onLastEnter` is called. A line with a server
 * error is shown in red with the message under the product (class "line-error").
 * Inputs have aria-labels "Quantité ligne 1", "Prix unitaire HT ligne 1"... (also used by the tests).
 */
export function LinesTable(props: LinesTableProps) {
  const { t } = useTranslation()
  const container = useRef<HTMLDivElement>(null)
  const options = { packaging: true, lots: 'none', prices: true, ...props.options }
  const editable = props.editable
  const errors = props.errors ?? {}

  function onKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    const target = event.target as HTMLElement
    if (event.key !== 'Enter' || target.dataset.nav === undefined || container.current === null) return
    event.preventDefault()
    const inputs = [...container.current.querySelectorAll<HTMLInputElement>('input[data-nav]:not([disabled])')]
    const next = inputs[inputs.indexOf(target as HTMLInputElement) + 1]
    if (next !== undefined) {
      next.focus()
      next.select()
    } else {
      props.onLastEnter?.()
    }
  }

  const label = (key: string, index: number) => t('documents.lines.inputLabel', { field: t(key), line: index + 1 })

  const columns: TableColumnsType<EditorLine> = [
    { key: 'no', title: '#', width: 48, render: (_v, _line, index) => index + 1 },
    {
      key: 'product',
      title: t('documents.lines.product'),
      render: (_v, line, index) => (
        <>
          <Typography.Text strong>{line.productCode}</Typography.Text> {line.description}
          {errors[index] !== undefined && (
            <Typography.Paragraph type="danger" role="alert" style={{ margin: 0 }}>
              {errors[index]}
            </Typography.Paragraph>
          )}
        </>
      ),
    },
  ]

  if (options.packaging) {
    columns.push({
      key: 'packaging',
      title: t('documents.lines.packaging'),
      width: 170,
      render: (_v, line, index) => {
        const product = props.products.get(line.productId)
        const unit = unitCode(product?.baseUnitCode ?? '')
        const packagings = product?.packagings ?? []
        const name = (id: number | null) =>
          id === null ? t('documents.lines.baseUnit', { unit }) : (packagings.find((p) => p.id === id)?.name ?? '…')
        if (!editable || line.fromSource) return name(line.packagingId)
        return (
          <Select
            aria-label={label('documents.lines.packaging', index)}
            style={{ width: '100%' }}
            value={line.packagingId === null ? 'base' : String(line.packagingId)}
            onChange={(value: string) => props.onChange(index, { packagingId: value === 'base' ? null : Number(value) })}
            options={[
              { value: 'base', label: t('documents.lines.baseUnit', { unit }) },
              ...packagings
                .filter((p) => p.active || p.id === line.packagingId)
                .map((p) => ({ value: String(p.id), label: `${p.name} (× ${formatQuantity(p.qtyPerPackage)})` })),
            ]}
          />
        )
      },
    })
  }

  if (options.lots === 'typed') {
    columns.push({
      key: 'lot',
      title: t('documents.lines.lot'),
      width: 260,
      render: (_v, line, index) => {
        const product = props.products.get(line.productId)
        if (!needsLot(product) && line.lotNumber === null) return null
        // read only, or a line copied with its lot (credit note returning goods: the invoice line's lot)
        if (!editable || (line.fromSource && line.lotId !== null)) return lotText(line)
        return (
          <div style={{ display: 'flex', gap: 6 }}>
            <Input
              data-nav
              aria-label={label('documents.lines.lotNumber', index)}
              placeholder={t('documents.lines.lotNumber')}
              value={line.lotNumber ?? ''}
              onChange={(event) => props.onChange(index, { lotNumber: event.target.value === '' ? null : event.target.value })}
            />
            <Input
              data-nav
              type="date"
              aria-label={label('documents.lines.expiry', index)}
              title={t('documents.lines.expiry')}
              status={product?.trackExpiry && !line.expiryDate ? 'warning' : undefined}
              value={line.expiryDate ?? ''}
              onChange={(event) => props.onChange(index, { expiryDate: event.target.value === '' ? null : event.target.value })}
            />
          </div>
        )
      },
    })
  }

  if (options.lots === 'select') {
    columns.push({
      key: 'lot',
      title: t('documents.lines.lot'),
      width: 220,
      render: (_v, line, index) => {
        const product = props.products.get(line.productId)
        if (!needsLot(product)) return null
        if (!editable) return lotText(line)
        return (
          <Select
            aria-label={label('documents.lines.lot', index)}
            style={{ width: '100%' }}
            placeholder={t('documents.lines.chooseLot')}
            value={line.lotId ?? undefined}
            onChange={(value: number) => props.onChange(index, { lotId: value })}
            options={props.lotOptions?.(line) ?? []}
          />
        )
      },
    })
  }

  columns.push({
    key: 'quantity',
    title: options.quantityLabel ?? t('documents.lines.quantity'),
    width: 120,
    render: (_v, line, index) =>
      editable ? (
        <DecimalInput
          data-nav
          aria-label={label('documents.lines.quantity', index)}
          value={line.quantity}
          status={line.quantity !== null && Number.isNaN(line.quantity) ? 'error' : undefined}
          onChange={(value) => props.onChange(index, { quantity: value })}
        />
      ) : (
        formatQuantity(line.quantity)
      ),
  })

  if (options.prices) {
    columns.push(
      {
        key: 'unitPrice',
        title: t('documents.lines.unitPriceHt'),
        width: 140,
        render: (_v, line, index) =>
          editable && options.priceEditable === false ? (
            // the level price: visible, never typed (the server fills it in); not in the Enter navigation
            <Input
              readOnly
              tabIndex={-1}
              variant="filled"
              aria-label={label('documents.lines.unitPriceHt', index)}
              title={t('documents.lines.priceLocked')}
              value={formatPrice(line.unitPriceHt)}
            />
          ) : editable ? (
            <DecimalInput
              data-nav
              aria-label={label('documents.lines.unitPriceHt', index)}
              value={line.unitPriceHt}
              status={line.unitPriceHt !== null && Number.isNaN(line.unitPriceHt) ? 'error' : undefined}
              onChange={(value) => props.onChange(index, { unitPriceHt: value })}
            />
          ) : (
            formatPrice(line.unitPriceHt)
          ),
      },
      {
        key: 'discount',
        title: t('documents.lines.discountPct'),
        width: 90,
        render: (_v, line, index) =>
          editable ? (
            <DecimalInput
              data-nav
              aria-label={label('documents.lines.discountPct', index)}
              value={line.discountPct}
              status={discountTooHigh(line.discountPct, options.maxDiscountPct) ? 'error' : undefined}
              title={
                options.maxDiscountPct !== undefined && options.maxDiscountPct !== null
                  ? t('documents.lines.maxDiscount', { max: formatRate(options.maxDiscountPct) })
                  : undefined
              }
              onChange={(value) => props.onChange(index, { discountPct: value })}
            />
          ) : (
            formatRate(line.discountPct)
          ),
      },
      {
        key: 'tax',
        title: t('documents.lines.tva'),
        width: 70,
        render: (_v, line) => (line.taxRatePct === null ? '' : `${formatRate(line.taxRatePct)} %`),
      },
    )
  }

  columns.push(...(props.extraColumns ?? []))

  if (options.prices) {
    columns.push({
      key: 'total',
      title: t('documents.lines.lineTotalHt'),
      width: 140,
      align: 'end',
      render: (_v, _line, index) => (
        <span data-line-total={index}>{formatMoney(props.lineTotals?.[index] ?? '', props.currency)}</span>
      ),
    })
  }

  if (editable && props.onRemove !== undefined) {
    columns.push({
      key: 'remove',
      width: 56,
      render: (_v, _line, index) => (
        <Button
          type="text"
          danger
          aria-label={t('documents.lines.removeLine', { line: index + 1 })}
          onClick={() => props.onRemove?.(index)}
        >
          ✕
        </Button>
      ),
    })
  }

  return (
    <div ref={container} onKeyDown={onKeyDown}>
      <Table<EditorLine>
        rowKey="key"
        size="small"
        columns={columns}
        dataSource={[...props.lines]}
        pagination={false}
        scroll={{ x: 'max-content' }}
        locale={{ emptyText: props.emptyText ?? t('documents.lines.empty') }}
        rowClassName={(_line, index) => (errors[index] !== undefined ? 'line-error' : '')}
      />
    </div>
  )
}

/** A typed discount above the allowed maximum (null max = no cap). */
function discountTooHigh(discount: number | null | undefined, max: number | null | undefined): boolean {
  return max !== undefined && max !== null && discount !== null && discount !== undefined && discount > max
}

function lotText(line: EditorLine): string {
  return [line.lotNumber, line.expiryDate].filter((v) => v !== null && v !== '').join(' · ')
}
