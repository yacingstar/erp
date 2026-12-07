import { AutoComplete, Col, Form, Input, InputNumber, Row, Select, Switch, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { DecimalInput } from '../components/DecimalInput'
import { decimalRule, email, LIMITS, maxLength, required } from '../crud/rules'
import { usePriceLevelOptions } from './options'
import { WILAYA_OPTIONS } from './wilayas'
import { systemName } from '../i18n/systemLabels'

/** The values of the customer / supplier form (the field names are those of the API request). */
export interface PartnerFormValues {
  code: string
  name: string
  contactName?: string | null
  address?: string | null
  wilaya?: string | null
  commune?: string | null
  phone?: string | null
  phone2?: string | null
  email?: string | null
  rc?: string | null
  nif?: string | null
  nis?: string | null
  ai?: string | null
  taxRegime?: 'NORMAL' | 'IFU'
  tvaExempt?: boolean
  priceLevelId?: number | null
  creditLimit?: number | null
  paymentTermsDays?: number | null
  notes?: string | null
}

const half = { xs: 24, md: 12 } as const

/**
 * The fields shared by the customer and the supplier forms. `customer` adds the sales terms (tax regime, TVA
 * exemption, price level, credit limit). `codeLocked`: the code can't be changed (the COMPTOIR customer).
 */
export function PartnerFormFields({ customer, codeLocked = false }: { customer: boolean; codeLocked?: boolean }) {
  const { t } = useTranslation()
  const levels = usePriceLevelOptions()

  return (
    <>
      <Typography.Title level={5}>{t('partner.identity')}</Typography.Title>
      <Row gutter={16}>
        <Col {...half}>
          <Form.Item
            name="code"
            label={t('fields.code')}
            rules={[required(t), maxLength(t, LIMITS.CODE)]}
            extra={codeLocked ? t('customers.counterLocked') : undefined}
          >
            <Input autoFocus={!codeLocked} disabled={codeLocked} />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item name="name" label={t('partner.name')} rules={[required(t), maxLength(t, LIMITS.NAME)]}>
            <Input />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item name="contactName" label={t('partner.contactName')} rules={[maxLength(t, LIMITS.NAME)]}>
            <Input />
          </Form.Item>
        </Col>
      </Row>

      <Typography.Title level={5}>{t('partner.contact')}</Typography.Title>
      <Row gutter={16}>
        <Col {...half}>
          <Form.Item name="phone" label={t('fields.phone')} rules={[maxLength(t, LIMITS.CODE)]}>
            <Input inputMode="tel" />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item name="phone2" label={t('partner.phone2')} rules={[maxLength(t, LIMITS.CODE)]}>
            <Input inputMode="tel" />
          </Form.Item>
        </Col>
        <Col span={24}>
          <Form.Item name="email" label={t('fields.email')} rules={[email(t), maxLength(t, LIMITS.TEXT)]}>
            <Input inputMode="email" />
          </Form.Item>
        </Col>
        <Col span={24}>
          <Form.Item name="address" label={t('fields.address')} rules={[maxLength(t, LIMITS.TEXT)]}>
            <Input.TextArea autoSize={{ minRows: 2, maxRows: 4 }} />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item name="wilaya" label={t('fields.wilaya')} rules={[maxLength(t, LIMITS.NAME)]}>
            <AutoComplete
              allowClear
              options={WILAYA_OPTIONS}
              filterOption={(input, option) => (option?.label ?? '').toLowerCase().includes(input.toLowerCase())}
            />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item name="commune" label={t('fields.commune')} rules={[maxLength(t, LIMITS.NAME)]}>
            <Input />
          </Form.Item>
        </Col>
      </Row>

      <Typography.Title level={5}>{t('partner.fiscal')}</Typography.Title>
      <Row gutter={16}>
        <Col {...half}>
          <Form.Item name="rc" label={t('fields.rc')} rules={[maxLength(t, LIMITS.CODE)]}>
            <Input />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item name="nif" label={t('fields.nif')} rules={[maxLength(t, LIMITS.CODE)]}>
            <Input />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item name="nis" label={t('fields.nis')} rules={[maxLength(t, LIMITS.CODE)]}>
            <Input />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item name="ai" label={t('fields.ai')} rules={[maxLength(t, LIMITS.CODE)]}>
            <Input />
          </Form.Item>
        </Col>
        {customer && (
          <>
            <Col {...half}>
              <Form.Item name="taxRegime" label={t('fields.taxRegime')}>
                <Select
                  options={[
                    { value: 'NORMAL', label: t('taxRegime.NORMAL') },
                    { value: 'IFU', label: t('taxRegime.IFU') },
                  ]}
                />
              </Form.Item>
            </Col>
            <Col {...half}>
              <Form.Item name="tvaExempt" label={t('customers.tvaExempt')} valuePropName="checked">
                <Switch />
              </Form.Item>
            </Col>
          </>
        )}
      </Row>

      <Typography.Title level={5}>{t('partner.terms')}</Typography.Title>
      <Row gutter={16}>
        {customer && (
          <>
            <Col {...half}>
              <Form.Item name="priceLevelId" label={t('customers.priceLevel')}>
                <Select
                  allowClear
                  loading={levels.isPending}
                  options={levels.options}
                  placeholder={
                    levels.defaultLevel
                      ? t('customers.defaultLevel', { name: systemName('priceLevel', levels.defaultLevel.name) })
                      : t('customers.defaultLevelShort')
                  }
                />
              </Form.Item>
            </Col>
            <Col {...half}>
              <Form.Item
                name="creditLimit"
                label={t('customers.creditLimit')}
                rules={[decimalRule(t, { min: 0, maxDecimals: 2 })]}
              >
                <DecimalInput placeholder={t('customers.noLimit')} suffix={t('money.DZD')} />
              </Form.Item>
            </Col>
          </>
        )}
        <Col {...half}>
          <Form.Item name="paymentTermsDays" label={t('partner.paymentTerms')}>
            <InputNumber min={0} max={3650} precision={0} style={{ width: '100%' }} suffix={t('partner.days')} />
          </Form.Item>
        </Col>
        <Col span={24}>
          <Form.Item name="notes" label={t('fields.notes')} rules={[maxLength(t, LIMITS.NOTES)]}>
            <Input.TextArea autoSize={{ minRows: 2, maxRows: 6 }} />
          </Form.Item>
        </Col>
      </Row>
    </>
  )
}
