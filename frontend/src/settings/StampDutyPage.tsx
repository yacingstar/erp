import { Alert, DatePicker, Form } from 'antd'
import dayjs, { type Dayjs } from 'dayjs'
import { useTranslation } from 'react-i18next'
import { useSession } from '../auth/session'
import { DecimalInput } from '../components/DecimalInput'
import { EntityDrawer } from '../crud/EntityDrawer'
import { activeColumn } from '../crud/activeColumn'
import { ListPage } from '../crud/ListPage'
import { decimalRule, requiredValue } from '../crud/rules'
import { useDrawerSelection } from '../crud/useDrawerSelection'
import { formatMoney, formatRate } from '../format/number'
import { stampDuty } from '../masterdata/api'
import type { StampDutyBracket } from '../masterdata/types'

interface StampDutyForm {
  validFrom: Dayjs | null
  amountFrom: number | null
  amountTo: number | null
  ratePct: number | null
  minAmount: number | null
}

/** Dates are shown and typed as dd/mm/yyyy in both languages (Latin digits). */
const DATE_FORMAT = 'DD/MM/YYYY'

/**
 * Droit de timbre: the brackets of the stamp duty on cash payments of invoices (rate % of the amount, with a
 * minimum). The company enters them from the current Loi de Finances: the application hard-codes nothing, hence the
 * note. Two active brackets with the same start date must not overlap (BRACKET_OVERLAP). Needs platform.settings.edit.
 */
export default function StampDutyPage() {
  const { t } = useTranslation()
  const { me, hasPermission } = useSession()
  const drawer = useDrawerSelection(stampDuty)
  const archive = stampDuty.useArchiveActions()
  const currency = me.currentCompany?.currency ?? 'DZD'
  const detail = drawer.detail

  return (
    <>
      <ListPage<StampDutyBracket>
        title={t('stampDuty.title')}
        queryKey={stampDuty.key}
        fetchList={stampDuty.fetchList}
        paged={false}
        searchable={false}
        editPermission="platform.settings.edit"
        note={<Alert type="warning" showIcon title={t('stampDuty.note')} />}
        newLabel={t('stampDuty.new')}
        onNew={drawer.openNew}
        onOpen={(row) => drawer.openEdit(row.id)}
        archive={archive}
        rowLabel={(row) => `${dayjs(row.validFrom).format(DATE_FORMAT)} · ${formatMoney(row.amountFrom, currency)}`}
        columns={[
          {
            key: 'validFrom',
            title: t('stampDuty.validFrom'),
            dataIndex: 'validFrom',
            render: (date: string) => dayjs(date).format(DATE_FORMAT),
          },
          {
            key: 'amountFrom',
            title: t('stampDuty.amountFrom'),
            dataIndex: 'amountFrom',
            align: 'end',
            render: (amount: number) => formatMoney(amount, currency),
          },
          {
            key: 'amountTo',
            title: t('stampDuty.amountTo'),
            dataIndex: 'amountTo',
            align: 'end',
            render: (amount: number | null) => (amount === null ? t('stampDuty.noLimit') : formatMoney(amount, currency)),
          },
          {
            key: 'ratePct',
            title: t('stampDuty.rate'),
            dataIndex: 'ratePct',
            align: 'end',
            render: (rate: number) => `${formatRate(rate)} %`,
          },
          {
            key: 'minAmount',
            title: t('stampDuty.minAmount'),
            dataIndex: 'minAmount',
            align: 'end',
            render: (amount: number) => formatMoney(amount, currency),
          },
          activeColumn(t),
        ]}
      />
      <EntityDrawer<StampDutyForm, StampDutyBracket>
        open={drawer.open}
        onClose={drawer.close}
        formKey={drawer.formKey}
        title={drawer.isEdit ? t('stampDuty.edit') : t('stampDuty.new')}
        loading={drawer.loading}
        loadError={drawer.loadError}
        readOnly={!hasPermission('platform.settings.edit')}
        initialValues={
          detail
            ? { ...detail, validFrom: dayjs(detail.validFrom) }
            : { amountFrom: 0, minAmount: 0 }
        }
        footerNote={<Alert type="info" showIcon title={t('stampDuty.note')} />}
        save={(values) => {
          const body = {
            validFrom: (values.validFrom as Dayjs).format('YYYY-MM-DD'),
            amountFrom: values.amountFrom,
            amountTo: values.amountTo,
            ratePct: values.ratePct as number,
            minAmount: values.minAmount,
          }
          return detail ? stampDuty.update(detail.id, body) : stampDuty.create(body)
        }}
        onSaved={() => {
          void archive.refresh()
          drawer.close()
        }}
      >
        {() => (
          <>
            <Form.Item name="validFrom" label={t('stampDuty.validFrom')} rules={[requiredValue(t)]}>
              <DatePicker format={DATE_FORMAT} style={{ width: '100%' }} />
            </Form.Item>
            <Form.Item
              name="amountFrom"
              label={t('stampDuty.amountFromHelp')}
              rules={[decimalRule(t, { min: 0, maxDecimals: 2 })]}
            >
              <DecimalInput suffix={t('money.DZD')} />
            </Form.Item>
            <Form.Item
              name="amountTo"
              label={t('stampDuty.amountToHelp')}
              dependencies={['amountFrom']}
              rules={[
                decimalRule(t, { min: 0, maxDecimals: 2 }),
                ({ getFieldValue }) => ({
                  validator: (_rule, value: number | null | undefined) => {
                    const from = (getFieldValue('amountFrom') as number | null | undefined) ?? 0
                    return value === null || value === undefined || Number.isNaN(value) || value > from
                      ? Promise.resolve()
                      : Promise.reject(new Error(t('stampDuty.toAfterFrom')))
                  },
                }),
              ]}
            >
              <DecimalInput placeholder={t('stampDuty.noLimit')} suffix={t('money.DZD')} />
            </Form.Item>
            <Form.Item
              name="ratePct"
              label={t('stampDuty.rate')}
              rules={[decimalRule(t, { required: true, min: 0, max: 100, maxDecimals: 2 })]}
            >
              <DecimalInput suffix="%" />
            </Form.Item>
            <Form.Item
              name="minAmount"
              label={t('stampDuty.minAmount')}
              rules={[decimalRule(t, { min: 0, maxDecimals: 2 })]}
            >
              <DecimalInput suffix={t('money.DZD')} />
            </Form.Item>
          </>
        )}
      </EntityDrawer>
    </>
  )
}
