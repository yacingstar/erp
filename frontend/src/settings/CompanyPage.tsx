import { useQueryClient } from '@tanstack/react-query'
import { Alert, App, AutoComplete, Button, Col, Flex, Form, Input, Row, Select, Skeleton, Switch, Typography } from 'antd'
import { useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api, ApiError } from '../api/client'
import { askReload, isStaleVersion } from '../api/staleVersion'
import { ME_KEY, useSession } from '../auth/session'
import { DecimalInput } from '../components/DecimalInput'
import { applyServerError } from '../crud/formErrors'
import { decimalRule, email, LIMITS, maxLength, required, requiredValue } from '../crud/rules'
import { errorMessage } from '../i18n/errorMessage'
import { COMPANY_KEY, useCompanySettings, useSaveCompanySettings } from '../masterdata/api'
import { companyRequest, LOGO_MAX_BYTES, LOGO_TYPES } from './companyRequest'
import type { CompanySettings, CompanySettingsRequest } from '../masterdata/types'
import { WILAYA_OPTIONS } from '../masterdata/wilayas'

const half = { xs: 24, md: 12 } as const

/**
 * Société: the legal identity of the current company (printed on every document): names, address, RC / NIF / NIS /
 * AI, bank (RIB), tax regime, capital social; the sales and print settings (stock négatif, remise maximale, langue
 * des documents) and the logo. The currency is shown but cannot be changed (DZD in v1). Changing it needs
 * platform.settings.edit; with platform.settings.view only (a Gérant) the page is read-only (V22).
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
        <CompanyForm key={company.data.version} company={company.data} />
      )}
    </Flex>
  )
}

function CompanyForm({ company }: { company: CompanySettings }) {
  const { t } = useTranslation()
  const { message, modal } = App.useApp()
  const { hasPermission } = useSession()
  const canEdit = hasPermission('platform.settings.edit')
  const queryClient = useQueryClient()
  const [form] = Form.useForm<CompanySettingsRequest>()
  const save = useSaveCompanySettings()
  const [alertText, setAlertText] = useState<string | null>(null)

  return (
    <Form<CompanySettingsRequest>
      form={form}
      layout="vertical"
      initialValues={company}
      disabled={!canEdit}
      style={{ maxWidth: 860 }}
      scrollToFirstError
      onFinish={(values) => {
        setAlertText(null)
        // PUT = the whole object: a field left out is reset by the server, so every field is ALWAYS sent
        save.mutate(companyRequest(values, company), {
          onSuccess: () => {
            void message.success(t('drawer.saved'))
            // the header shows the company name: refresh "me"
            void queryClient.invalidateQueries({ queryKey: ME_KEY })
          },
          onError: (error) => {
            if (isStaleVersion(error)) {
              // someone else saved the settings meanwhile: reload them (the form starts again from the server's)
              askReload(modal, t, () => void queryClient.invalidateQueries({ queryKey: COMPANY_KEY }))
            } else setAlertText(applyServerError(form, t, error))
          },
        })
      }}
    >
      {!canEdit && <Alert type="info" showIcon title={t('company.readOnly')} style={{ marginBottom: 16 }} />}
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
          <Form.Item
            name="capitalSocial"
            label={t('company.capitalSocial')}
            extra={t('company.capitalSocialHelp')}
            rules={[decimalRule(t, { min: 0, maxDecimals: 2 })]}
          >
            <DecimalInput suffix={t('money.DZD')} />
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

      <Typography.Title level={5}>{t('company.salesAndPrint')}</Typography.Title>
      <Row gutter={16}>
        <Col {...half}>
          <Form.Item
            name="maxDiscountPct"
            label={t('company.maxDiscountPct')}
            extra={t('company.maxDiscountPctHelp')}
            rules={[decimalRule(t, { min: 0, max: 100, maxDecimals: 2 })]}
          >
            <DecimalInput suffix="%" />
          </Form.Item>
        </Col>
        <Col {...half}>
          <Form.Item name="documentLanguage" label={t('company.documentLanguage')} extra={t('company.documentLanguageHelp')}>
            <Select
              aria-label={t('company.documentLanguage')}
              options={(['FR', 'AR', 'BILINGUAL'] as const).map((value) => ({ value, label: t(`print.languages.${value}`) }))}
            />
          </Form.Item>
        </Col>
      </Row>

      {canEdit ? <LogoField hasLogo={company.hasLogo} /> : null}

      {canEdit && (
        <Button type="primary" htmlType="submit" loading={save.isPending}>
          {t('common.save')}
        </Button>
      )}
    </Form>
  )
}

/**
 * The logo printed on the documents: PNG or JPEG, at most 500 KB (checked here for a quick message, and by the server
 * on the file's first bytes). Its own endpoints: upload, preview (GET), delete. Not part of the settings PUT.
 */
function LogoField({ hasLogo }: { hasLogo: boolean }) {
  const { t } = useTranslation()
  const { message, modal } = App.useApp()
  const queryClient = useQueryClient()
  const input = useRef<HTMLInputElement>(null)
  const [present, setPresent] = useState(hasLogo)
  const [version, setVersion] = useState(0)
  const [busy, setBusy] = useState(false)
  const [problem, setProblem] = useState<string | null>(null)

  async function upload(file: File) {
    setProblem(null)
    if (!LOGO_TYPES.includes(file.type)) {
      setProblem(t('company.logoFormat'))
      return
    }
    if (file.size > LOGO_MAX_BYTES) {
      setProblem(t('company.logoTooLarge'))
      return
    }
    setBusy(true)
    try {
      const form = new FormData()
      form.append('file', file)
      await api.upload('/settings/company/logo', form)
      setPresent(true)
      setVersion((v) => v + 1)
      void queryClient.invalidateQueries({ queryKey: COMPANY_KEY })
      void message.success(t('company.logoSaved'))
    } catch (error) {
      const code = error instanceof ApiError ? error.code : ''
      setProblem(
        code === 'FILE_TOO_LARGE'
          ? t('company.logoTooLarge')
          : code === 'UNSUPPORTED_FORMAT'
            ? t('company.logoFormat')
            : errorMessage(t, error),
      )
    } finally {
      setBusy(false)
    }
  }

  function askDelete() {
    modal.confirm({
      title: t('company.logoDeleteTitle'),
      okText: t('documents.actions.delete'),
      okButtonProps: { danger: true },
      cancelText: t('common.cancel'),
      onOk: async () => {
        try {
          await api.delete('/settings/company/logo')
          setPresent(false)
          void queryClient.invalidateQueries({ queryKey: COMPANY_KEY })
        } catch (error) {
          setProblem(errorMessage(t, error))
        }
      },
    })
  }

  return (
    <>
      <Typography.Title level={5}>{t('company.logo')}</Typography.Title>
      <Flex vertical gap={8} style={{ marginBottom: 24 }}>
        {present ? (
          <img
            src={`/api/settings/company/logo?v=${version}`}
            alt={t('company.logo')}
            data-testid="logo-preview"
            style={{ maxWidth: 200, maxHeight: 120, objectFit: 'contain', border: '1px solid #f0f0f0', padding: 4 }}
          />
        ) : (
          <Typography.Text type="secondary">{t('company.noLogo')}</Typography.Text>
        )}
        <Typography.Text type="secondary">{t('company.logoHelp')}</Typography.Text>
        <Flex gap={8}>
          <input
            ref={input}
            type="file"
            accept="image/png,image/jpeg"
            aria-label={t('company.logoFile')}
            style={{ display: 'none' }}
            onChange={(event) => {
              const file = event.target.files?.[0]
              event.target.value = ''
              if (file !== undefined) void upload(file)
            }}
          />
          <Button loading={busy} onClick={() => input.current?.click()}>
            {present ? t('company.logoReplace') : t('company.logoUpload')}
          </Button>
          {present && (
            <Button danger onClick={askDelete} disabled={busy}>
              {t('company.logoDelete')}
            </Button>
          )}
        </Flex>
        {problem !== null && <Alert type="error" showIcon title={problem} />}
      </Flex>
    </>
  )
}
