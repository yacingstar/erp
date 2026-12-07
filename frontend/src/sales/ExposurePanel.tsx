import { Alert, Card, Descriptions, Skeleton, Tag, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { formatMoney } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import { useExposure } from './exposure'
import type { CustomerExposure } from './types'
import { codeAndName, systemName } from '../i18n/systemLabels'

/**
 * Side panel of the sales editor (and the counter's chosen customer): price level, payment terms, credit limit,
 * balance, open delivery notes and what is still available (red when negative), TVA-exempt / IFU tags.
 */
export function ExposurePanel({ customerId, currency }: { customerId: number | undefined | null; currency: string }) {
  const { t } = useTranslation()
  const exposure = useExposure(customerId)
  if (customerId === undefined || customerId === null) {
    return (
      <Card size="small" title={t('sales.exposure.title')}>
        <Typography.Text type="secondary">{t('sales.exposure.chooseCustomer')}</Typography.Text>
      </Card>
    )
  }
  return (
    <Card size="small" title={t('sales.exposure.title')} data-testid="exposure-panel">
      {exposure.isPending ? (
        <Skeleton active paragraph={{ rows: 4 }} />
      ) : exposure.error ? (
        <Alert type="warning" showIcon title={errorMessage(t, exposure.error)} />
      ) : (
        <ExposureView exposure={exposure.data} currency={currency} />
      )}
    </Card>
  )
}

export function ExposureView({ exposure: e, currency }: { exposure: CustomerExposure; currency: string }) {
  const { t } = useTranslation()
  const money = (value: number) => formatMoney(value, currency)
  return (
    <>
      <Typography.Text strong>{codeAndName('customer', { code: e.customerCode, name: e.customerName })}</Typography.Text>
      <div style={{ margin: '4px 0 8px' }}>
        {e.counterCustomer && <Tag color="blue">{t('sales.counterCustomer')}</Tag>}
        {e.tvaExempt && <Tag color="purple">{t('sales.mentions.customerTvaExempt')}</Tag>}
        {!e.tvaExempt && e.taxRegime === 'IFU' && <Tag color="purple">{t('sales.mentions.customerIfu')}</Tag>}
      </div>
      <Descriptions size="small" column={1}>
        <Descriptions.Item label={t('sales.exposure.priceLevel')}>
          <span data-exposure="priceLevel">{e.priceLevelName ? systemName('priceLevel', e.priceLevelName) : '—'}</span>
        </Descriptions.Item>
        <Descriptions.Item label={t('sales.exposure.paymentTerms')}>
          <span data-exposure="paymentTerms">{t('sales.exposure.days', { count: e.paymentTermsDays })}</span>
        </Descriptions.Item>
        <Descriptions.Item label={t('sales.exposure.creditLimit')}>
          <span data-exposure="creditLimit">{e.creditLimit === null ? t('sales.exposure.noLimit') : money(e.creditLimit)}</span>
        </Descriptions.Item>
        <Descriptions.Item label={t('sales.exposure.balance')}>
          <span data-exposure="balance">{money(e.balance)}</span>
        </Descriptions.Item>
        <Descriptions.Item label={t('sales.exposure.openDeliveries')}>
          <span data-exposure="openDeliveries">{money(e.openDeliveries)}</span>
        </Descriptions.Item>
        {e.available !== null && (
          <Descriptions.Item label={t('sales.exposure.available')}>
            <Typography.Text strong type={e.available < 0 ? 'danger' : 'success'} data-exposure="available">
              {money(e.available)}
            </Typography.Text>
          </Descriptions.Item>
        )}
      </Descriptions>
    </>
  )
}
