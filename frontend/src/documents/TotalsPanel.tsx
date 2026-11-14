import { Card, Divider, Flex, Tag, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { formatMoney, formatRate } from '../format/number'

type Amount = number | string

/** The totals of a document, from the server (numbers) or from the live preview (strings): same shape. */
export interface TotalsView {
  subtotalHt: Amount
  globalDiscountPct?: Amount | null
  globalDiscountAmount: Amount
  totalHt: Amount
  taxes: readonly { ratePct: Amount; baseHt: Amount; tva: Amount }[]
  totalTva: Amount
  stampDuty: Amount
  totalTtc: Amount
}

export interface TotalsPanelProps {
  totals: TotalsView
  currency: string
  /** show the stamp duty line (invoices) */
  showStamp?: boolean
  /** true = computed in the browser while typing (shows "Aperçu"); false = the server's totals */
  preview?: boolean
  /** extra lines under the totals (landed costs of a reception...) */
  extra?: React.ReactNode
}

/**
 * Totals of a document: Total HT brut, remise globale (x %), Total HT, TVA per rate (base + amount), timbre, TTC.
 * Amounts formatted like the rest of the app ("1 234,56 DA"). Each value has data-total="<name>" for the tests.
 */
export function TotalsPanel({ totals, currency, showStamp = false, preview = false, extra }: TotalsPanelProps) {
  const { t } = useTranslation()
  const money = (value: Amount) => formatMoney(value, currency)
  const discount = Number(totals.globalDiscountAmount) !== 0

  return (
    <Card
      size="small"
      title={t('documents.totals.title')}
      extra={preview ? <Tag color="blue">{t('documents.totals.preview')}</Tag> : null}
      style={{ minWidth: 300 }}
    >
      <Flex vertical gap={4}>
        {discount && (
          <>
            <Row label={t('documents.totals.subtotalHt')} value={money(totals.subtotalHt)} name="subtotalHt" />
            <Row
              label={t('documents.totals.globalDiscount', { pct: formatRate(totals.globalDiscountPct ?? 0) })}
              value={`- ${money(totals.globalDiscountAmount)}`}
              name="globalDiscountAmount"
            />
          </>
        )}
        <Row label={t('documents.totals.totalHt')} value={money(totals.totalHt)} name="totalHt" strong />
        {totals.taxes.map((tax) => (
          <Row
            key={String(tax.ratePct)}
            label={t('documents.totals.tvaRate', { rate: formatRate(tax.ratePct), base: money(tax.baseHt) })}
            value={money(tax.tva)}
            name={`tva-${formatRate(tax.ratePct)}`}
          />
        ))}
        <Row label={t('documents.totals.totalTva')} value={money(totals.totalTva)} name="totalTva" />
        {showStamp && <Row label={t('documents.totals.stampDuty')} value={money(totals.stampDuty)} name="stampDuty" />}
        <Divider style={{ margin: '6px 0' }} />
        <Row label={t('documents.totals.totalTtc')} value={money(totals.totalTtc)} name="totalTtc" strong big />
        {extra}
      </Flex>
    </Card>
  )
}

function Row(props: { label: string; value: string; name: string; strong?: boolean; big?: boolean }) {
  return (
    <Flex justify="space-between" gap={16}>
      <Typography.Text strong={props.strong}>{props.label}</Typography.Text>
      <Typography.Text strong={props.strong} data-total={props.name} style={props.big ? { fontSize: 16 } : undefined}>
        {props.value}
      </Typography.Text>
    </Flex>
  )
}
