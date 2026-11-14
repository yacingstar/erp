import { useQueryClient } from '@tanstack/react-query'
import { Alert, App, AutoComplete, Button, Col, Flex, Form, Input, Row, Select, Skeleton, Switch, Typography } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { ME_KEY } from '../auth/session'
import { applyServerError } from '../crud/formErrors'
import { email, LIMITS, maxLength, required, requiredValue } from '../crud/rules'
import { errorMessage } from '../i18n/errorMessage'
import { useCompanySettings, useSaveCompanySettings } from '../masterdata/api'
import type { CompanySettings, CompanySettingsRequest } from '../masterdata/types'
import { WILAYA_OPTIONS } from '../masterdata/wilayas'

const half = { xs: 24, md: 12 } as const

/**
 * Société: the legal identity of the current company (printed on every document): names, address, RC / NIF / NIS /
 * AI, bank (RIB), tax regime. The currency is shown but cannot be changed (DZD in v1). Needs platform.settings.edit.
 */
export default function CompanyPage() {
  const { t } = useTranslation()
  const company = useCompanySettings()

  return (
    <Flex vertical gap={16}>
      <Typography.Title level={3} style={{ margin: 0 }}>
        {t('company.title')}
      </Typography.Title>
      {company.isPending ? (
        <Skeleton active paragraph={{ rows: 10 }} />
      ) : company.error ? (
        <Alert type="error" showIcon title={errorMessage(t, company.error)} />
      ) : (
        <CompanyForm company={company.data} />
      )}
    </Flex>
  )
}

function CompanyForm({ company }: { company: CompanySettings }) {
  const { t } = useTranslation()
  const { message } = App.useApp()
  const queryClient = useQueryClient()
  const [form] = Form.useForm<CompanySettingsRequest>()
  const save = useSaveCompanySettings()
  const [alertText, setAlertText] = useState<string | null>(null)

  return (
    <Form<CompanySettingsRequest>
      form={form}
      layout="vertical"
      initialValues={company}
      style={{ maxWidth: 860 }}
      scrollToFirstError
      onFinish={(values) => {
        setAlertText(null)
        // PUT = the whole object: a field left out is reset by the server, so allowNegativeStock is ALWAYS sent
        save.mutate({ ...values, allowNegativeStock: values.allowNegativeStock === true }, {
          onSuccess: () => {
            void message.success(t('drawer.saved'))
            // the header shows the company name: refresh "me"
            void queryClient.invalidateQueries({ queryKey: ME_KEY })
          },
          onError: (error) => setAlertText(applyServerError(form, t, error)),
        })
      }}
    >
      {alertText !== null && <Alert type="error" showIcon title={alertText} style={{ marginBottom: 16 }} />}

      <Typography.Title level={5}>{t('company.identity')}</Typography.Title>
      <Row gutter={16}>
        <Col {...half}>
          <Form.Item name="legalName" label={t('company.legalName')} rules={[required(t), maxLength(t, LIMITS.NAME)]}>
            <Input />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item name="tradeName" label={t('company.tradeName')} rules={[maxLength(t, LIMITS.NAME)]}>
            <Input />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item name="legalForm" label={t('company.legalForm')} rules={[maxLength(t, LIMITS.CODE)]}>
            <Input placeholder="SARL, EURL, SPA…" />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item name="taxRegime" label={t('fields.taxRegime')} rules={[requiredValue(t)]}>
            <Select
              options={[
                { value: 'NORMAL', label: t('taxRegime.NORMAL') },
                { value: 'IFU', label: t('taxRegime.IFU') },
              ]}
            />
          </Form.Item>
        </Col>
      </Row>

      <Typography.Title level={5}>{t('company.fiscal')}</Typography.Title>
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
      </Row>

      <Typography.Title level={5}>{t('company.contact')}</Typography.Title>
      <Row gutter={16}>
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
        <Col {...half}>
          <Form.Item name="phone" label={t('fields.phone')} rules={[maxLength(t, LIMITS.CODE)]}>
            <Input inputMode="tel" />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item name="email" label={t('fields.email')} rules={[email(t), maxLength(t, LIMITS.TEXT)]}>
            <Input inputMode="email" />
          </Form.Item>
        </Col>
      </Row>

      <Typography.Title level={5}>{t('company.bank')}</Typography.Title>
      <Row gutter={16}>
        <Col {...half}>
          <Form.Item name="rib" label={t('company.rib')} rules={[maxLength(t, LIMITS.CODE)]}>
            <Input />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item name="bankName" label={t('company.bankName')} rules={[maxLength(t, LIMITS.NAME)]}>
            <Input />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item label={t('company.currency')} htmlFor="currency" extra={t('company.currencyHelp')}>
            <Input id="currency" value={company.currency} disabled />
          </Form.Item>
        </Col>
      </Row>

      <Typography.Title level={5}>{t('company.stock')}</Typography.Title>
      <Form.Item
        name="allowNegativeStock"
        label={t('company.allowNegativeStock')}
        valuePropName="checked"
        extra={t('company.allowNegativeStockHelp')}
      >
        <Switch />
      </Form.Item>

      <Button type="primary" htmlType="submit" loading={save.isPending}>
        {t('common.save')}
      </Button>
    </Form>
  )
}
