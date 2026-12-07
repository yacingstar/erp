import { Flex, Form, Input, InputNumber, Switch, Tabs, Tag, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { DecimalInput } from '../components/DecimalInput'
import { useSession } from '../auth/session'
import { EntityDrawer } from '../crud/EntityDrawer'
import { activeColumn } from '../crud/activeColumn'
import { ListPage } from '../crud/ListPage'
import { decimalRule, LIMITS, maxLength, required } from '../crud/rules'
import { useDrawerSelection } from '../crud/useDrawerSelection'
import { formatRate } from '../format/number'
import { priceLevels, taxRates, units } from './api'
import type { PriceLevel, TaxRate, Unit } from './types'
import { systemName } from '../i18n/systemLabels'

/**
 * Référentiels: the three small reference tables of the company, as tabs: TVA rates, units, price levels.
 * Each tab = a <ListPage> (not paged) + an <EntityDrawer>: the shortest example of the pattern every master-data
 * screen follows. Reading needs masterdata.view (the route), changing needs masterdata.edit.
 */
export default function ReferenceDataPage() {
  const { t } = useTranslation()
  return (
    <Flex vertical gap={8}>
      <Typography.Title level={3} style={{ margin: 0 }}>
        {t('reference.title')}
      </Typography.Title>
      <Tabs
        items={[
          { key: 'tax', label: t('reference.tabTax'), children: <TaxRatesTab /> },
          { key: 'units', label: t('reference.tabUnits'), children: <UnitsTab /> },
          { key: 'levels', label: t('reference.tabLevels'), children: <PriceLevelsTab /> },
        ]}
      />
    </Flex>
  )
}

// ---------- TVA ----------

interface TaxRateForm {
  code: string
  name: string
  rate: number | null
}

function TaxRatesTab() {
  const { t } = useTranslation()
  const { hasPermission } = useSession()
  const drawer = useDrawerSelection(taxRates)
  const archive = taxRates.useArchiveActions()

  return (
    <>
      <ListPage<TaxRate>
        queryKey={taxRates.key}
        fetchList={taxRates.fetchList}
        paged={false}
        editPermission="masterdata.edit"
        columns={[
          { key: 'code', title: t('fields.code'), dataIndex: 'code' },
          { key: 'name', title: t('fields.name'), dataIndex: 'name', render: (name: string, row) => systemName('taxRate', name, row.code) },
          { key: 'rate', title: t('taxRates.rate'), dataIndex: 'rate', align: 'end', render: (rate: number) => `${formatRate(rate)} %` },
          activeColumn(t),
        ]}
        newLabel={t('taxRates.new')}
        onNew={drawer.openNew}
        onOpen={(row) => drawer.openEdit(row.id)}
        archive={archive}
        rowLabel={(row) => row.code}
      />
      <EntityDrawer<TaxRateForm, TaxRate>
        open={drawer.open}
        onClose={drawer.close}
        formKey={drawer.formKey}
        title={drawer.isEdit ? t('taxRates.edit') : t('taxRates.new')}
        loading={drawer.loading}
        loadError={drawer.loadError}
        readOnly={!hasPermission('masterdata.edit')}
        initialValues={drawer.detail ?? {}}
        save={(values) => {
          const body = { code: values.code, name: values.name, rate: values.rate as number }
          return drawer.detail ? taxRates.update(drawer.detail.id, body) : taxRates.create(body)
        }}
        onSaved={() => {
          void archive.refresh()
          drawer.close()
        }}
      >
        {() => (
          <>
            <Form.Item name="code" label={t('fields.code')} rules={[required(t), maxLength(t, LIMITS.CODE)]}>
              <Input autoFocus />
            </Form.Item>
            <Form.Item name="name" label={t('fields.name')} rules={[required(t), maxLength(t, LIMITS.NAME)]}>
              <Input />
            </Form.Item>
            <Form.Item
              name="rate"
              label={t('taxRates.rate')}
              rules={[decimalRule(t, { required: true, min: 0, max: 100, maxDecimals: 2 })]}
            >
              <DecimalInput suffix="%" />
            </Form.Item>
          </>
        )}
      </EntityDrawer>
    </>
  )
}

// ---------- units ----------

interface UnitForm {
  code: string
  nameFr: string
  nameAr: string | null
}

function UnitsTab() {
  const { t } = useTranslation()
  const { hasPermission } = useSession()
  const drawer = useDrawerSelection(units)
  const archive = units.useArchiveActions()

  return (
    <>
      <ListPage<Unit>
        queryKey={units.key}
        fetchList={units.fetchList}
        paged={false}
        editPermission="masterdata.edit"
        columns={[
          { key: 'code', title: t('fields.code'), dataIndex: 'code' },
          { key: 'nameFr', title: t('fields.nameFr'), dataIndex: 'nameFr' },
          { key: 'nameAr', title: t('fields.nameAr'), dataIndex: 'nameAr', render: (value: string | null) => <span dir="rtl">{value}</span> },
          activeColumn(t),
        ]}
        newLabel={t('units.new')}
        onNew={drawer.openNew}
        onOpen={(row) => drawer.openEdit(row.id)}
        archive={archive}
        rowLabel={(row) => row.code}
      />
      <EntityDrawer<UnitForm, Unit>
        open={drawer.open}
        onClose={drawer.close}
        formKey={drawer.formKey}
        title={drawer.isEdit ? t('units.edit') : t('units.new')}
        loading={drawer.loading}
        loadError={drawer.loadError}
        readOnly={!hasPermission('masterdata.edit')}
        initialValues={drawer.detail ?? {}}
        fieldMap={{ DUPLICATE_NAME: 'nameFr' }}
        save={(values) => {
          const body = { code: values.code, nameFr: values.nameFr, nameAr: values.nameAr }
          return drawer.detail ? units.update(drawer.detail.id, body) : units.create(body)
        }}
        onSaved={() => {
          void archive.refresh()
          drawer.close()
        }}
      >
        {() => (
          <>
            <Form.Item name="code" label={t('fields.code')} rules={[required(t), maxLength(t, LIMITS.CODE)]}>
              <Input autoFocus />
            </Form.Item>
            <Form.Item name="nameFr" label={t('fields.nameFr')} rules={[required(t), maxLength(t, LIMITS.NAME)]}>
              <Input />
            </Form.Item>
            <Form.Item name="nameAr" label={t('fields.nameAr')} rules={[maxLength(t, LIMITS.NAME)]}>
              <Input dir="rtl" />
            </Form.Item>
          </>
        )}
      </EntityDrawer>
    </>
  )
}

// ---------- price levels ----------

interface PriceLevelForm {
  name: string
  sortOrder: number | null
  isDefault: boolean
}

function PriceLevelsTab() {
  const { t } = useTranslation()
  const { hasPermission } = useSession()
  const drawer = useDrawerSelection(priceLevels)
  const archive = priceLevels.useArchiveActions()

  return (
    <>
      <ListPage<PriceLevel>
        queryKey={priceLevels.key}
        fetchList={priceLevels.fetchList}
        paged={false}
        editPermission="masterdata.edit"
        columns={[
          {
            key: 'name',
            title: t('fields.name'),
            dataIndex: 'name',
            render: (name: string, row) => (
              <Flex gap={8} align="center">
                {systemName('priceLevel', name)}
                {row.isDefault && <Tag color="blue">{t('priceLevels.default')}</Tag>}
              </Flex>
            ),
          },
          { key: 'sortOrder', title: t('priceLevels.sortOrder'), dataIndex: 'sortOrder', align: 'end' },
          activeColumn(t),
        ]}
        newLabel={t('priceLevels.new')}
        onNew={drawer.openNew}
        onOpen={(row) => drawer.openEdit(row.id)}
        archive={{ ...archive, disabledReason: (row) => (row.isDefault ? t('errors.CANNOT_ARCHIVE_DEFAULT') : null) }}
        rowLabel={(row) => systemName('priceLevel', row.name)}
      />
      <EntityDrawer<PriceLevelForm, PriceLevel>
        open={drawer.open}
        onClose={drawer.close}
        formKey={drawer.formKey}
        title={drawer.isEdit ? t('priceLevels.edit') : t('priceLevels.new')}
        loading={drawer.loading}
        loadError={drawer.loadError}
        readOnly={!hasPermission('masterdata.edit')}
        initialValues={drawer.detail ?? { sortOrder: 0, isDefault: false }}
        save={(values) => {
          const body = { name: values.name, sortOrder: values.sortOrder ?? 0, isDefault: values.isDefault }
          return drawer.detail ? priceLevels.update(drawer.detail.id, body) : priceLevels.create(body)
        }}
        onSaved={() => {
          void archive.refresh()
          drawer.close()
        }}
      >
        {() => (
          <>
            <Form.Item name="name" label={t('fields.name')} rules={[required(t), maxLength(t, LIMITS.NAME)]}>
              <Input autoFocus />
            </Form.Item>
            <Form.Item name="sortOrder" label={t('priceLevels.sortOrder')}>
              <InputNumber min={0} max={9999} precision={0} style={{ width: 120 }} />
            </Form.Item>
            <Form.Item
              name="isDefault"
              label={t('priceLevels.default')}
              valuePropName="checked"
              extra={t('priceLevels.defaultHelp')}
            >
              {/* the current default can't be switched off: choose another default instead (DEFAULT_LEVEL_REQUIRED) */}
              <Switch disabled={drawer.detail?.isDefault === true} />
            </Form.Item>
          </>
        )}
      </EntityDrawer>
    </>
  )
}
