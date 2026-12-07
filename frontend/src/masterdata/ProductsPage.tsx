import { useQueryClient } from '@tanstack/react-query'
import { Col, Form, Input, Row, Select, Switch, TreeSelect, Typography } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSession } from '../auth/session'
import { DecimalInput } from '../components/DecimalInput'
import { EntityDrawer } from '../crud/EntityDrawer'
import { activeColumn } from '../crud/activeColumn'
import { ListPage } from '../crud/ListPage'
import { decimalRule, LIMITS, maxLength, required, requiredValue } from '../crud/rules'
import { useDrawerSelection } from '../crud/useDrawerSelection'
import { formatMoney, formatRate } from '../format/number'
import { isLanguage } from '../i18n'
import { products } from './api'
import { ImportButton } from './import/ImportButton'
import { useFamilyTreeOptions, useTaxRateOptions, useUnitOptions } from './options'
import { PackagingsTab } from './PackagingsTab'
import { PricesTab } from './PricesTab'
import type { ProductDetail, ProductListItem } from './types'
import { unitCode } from '../i18n/systemLabels'

/** The values of the product form (the field names are those of the API request). */
interface ProductFormValues {
  code: string
  barcode: string | null
  nameFr: string
  nameAr: string | null
  familyId: number | null
  baseUnitId: number | null
  taxRateId: number | null
  minStock: number | null
  trackLots: boolean
  trackExpiry: boolean
  notes: string | null
}

const NEW_PRODUCT: Partial<ProductFormValues> = { trackLots: false, trackExpiry: false }

/**
 * Produits: the list (search, family filter, status, paging, sorting, import) and the side form with 3 tabs:
 *   Général          the product itself (code, names, family, unit, TVA, stock, lots...)
 *   Conditionnements the packagings (carton, palette...), edited inline
 *   Prix             the price grid (levels x base unit / packagings), editable with masterdata.prices.edit
 * Packagings and prices exist only for a saved product: after "Enregistrer" of a new product the form stays open
 * in edit mode so they can be filled.
 */
export default function ProductsPage() {
  const { t, i18n } = useTranslation()
  const queryClient = useQueryClient()
  const { me, hasPermission } = useSession()
  const language = isLanguage(i18n.language) ? i18n.language : 'fr'
  const canEdit = hasPermission('masterdata.edit')
  const drawer = useDrawerSelection(products)
  const archive = products.useArchiveActions()
  const [familyFilter, setFamilyFilter] = useState<number>()
  const [pricesDirty, setPricesDirty] = useState(false)
  const families = useFamilyTreeOptions()
  const units = useUnitOptions()
  const taxRates = useTaxRateOptions()
  const detail = drawer.detail
  const currency = me.currentCompany?.currency ?? 'DZD'

  // the designation column and its sort follow the language (French name if there is no Arabic one)
  const nameField = language === 'ar' ? 'nameAr' : 'nameFr'

  return (
    <>
      <ListPage<ProductListItem>
        title={t('products.title')}
        queryKey={products.key}
        fetchList={products.fetchList}
        editPermission="masterdata.edit"
        searchPlaceholder={t('products.searchPlaceholder')}
        filters={{ familyId: familyFilter }}
        filtersNode={
          <TreeSelect
            allowClear
            showSearch
            treeNodeFilterProp="title"
            treeDefaultExpandAll
            style={{ width: 220 }}
            placeholder={t('products.family')}
            aria-label={t('products.familyFilter')}
            loading={families.isPending}
            treeData={families.options}
            value={familyFilter}
            onChange={(value: number | undefined) => setFamilyFilter(value)}
          />
        }
        toolbarExtra={<ImportButton type="products" />}
        newLabel={t('products.new')}
        onNew={drawer.openNew}
        onOpen={(row) => drawer.openEdit(row.id)}
        archive={archive}
        rowLabel={(row) => row.code}
        columns={[
          { key: 'code', title: t('fields.code'), dataIndex: 'code', sorter: true },
          {
            key: nameField,
            title: t('products.designation'),
            sorter: true,
            render: (_value, row) => (language === 'ar' && row.nameAr ? <span dir="rtl">{row.nameAr}</span> : row.nameFr),
          },
          { key: 'family', title: t('products.family'), dataIndex: 'familyName' },
          { key: 'unit', title: t('products.unit'), dataIndex: 'baseUnitCode', render: (code: string) => unitCode(code) },
          {
            key: 'tax',
            title: t('products.tax'),
            dataIndex: 'taxRate',
            align: 'end',
            render: (rate: number) => `${formatRate(rate)} %`,
          },
          activeColumn(t),
        ]}
      />

      <EntityDrawer<ProductFormValues, ProductDetail>
        open={drawer.open}
        onClose={drawer.close}
        formKey={drawer.formKey}
        title={detail ? `${detail.code} — ${detail.nameFr}` : t('products.new')}
        width={820}
        loading={drawer.loading}
        loadError={drawer.loadError}
        readOnly={!canEdit}
        initialValues={detail ?? NEW_PRODUCT}
        formTabLabel={t('products.tabGeneral')}
        extraDirty={pricesDirty}
        footerNote={drawer.isEdit ? undefined : <Typography.Text type="secondary">{t('products.saveFirst')}</Typography.Text>}
        extraTabs={[
          {
            key: 'packagings',
            label: t('products.tabPackagings'),
            disabled: detail === undefined,
            children:
              detail === undefined ? null : (
                <PackagingsTab
                  productId={detail.id}
                  packagings={detail.packagings}
                  baseUnitCode={detail.baseUnitCode}
                  canEdit={canEdit}
                />
              ),
          },
          {
            key: 'prices',
            label: t('products.tabPrices'),
            disabled: detail === undefined,
            children:
              detail === undefined ? null : (
                <PricesTab
                  productId={detail.id}
                  baseUnitCode={detail.baseUnitCode}
                  canEdit={hasPermission('masterdata.prices.edit')}
                  onDirtyChange={setPricesDirty}
                />
              ),
          },
        ]}
        save={(values) => {
          const body = {
            ...values,
            baseUnitId: values.baseUnitId as number,
            taxRateId: values.taxRateId as number,
          }
          // PUT with the version of the loaded product (V22: 409 STALE_VERSION if someone saved it meanwhile)
          return detail ? products.update(detail.id, { ...body, version: detail.version }) : products.create(body)
        }}
        onReload={() => queryClient.invalidateQueries({ queryKey: products.key })}
        onSaved={(saved) => {
          void archive.refresh()
          if (detail) drawer.close()
          else drawer.openEdit(saved.id) // keep going: add packagings and prices
        }}
      >
        {() => (
          <>
            <Row gutter={16}>
              <Col xs={24} md={12}>
                <Form.Item name="code" label={t('fields.code')} rules={[required(t), maxLength(t, LIMITS.CODE)]}>
                  <Input autoFocus />
                </Form.Item>
              </Col>
              <Col xs={24} md={12}>
                <Form.Item name="barcode" label={t('fields.barcode')} rules={[maxLength(t, LIMITS.BARCODE)]}>
                  <Input inputMode="numeric" />
                </Form.Item>
              </Col>
              <Col span={24}>
                <Form.Item name="nameFr" label={t('fields.nameFr')} rules={[required(t), maxLength(t, LIMITS.NAME)]}>
                  <Input />
                </Form.Item>
              </Col>
              <Col span={24}>
                <Form.Item name="nameAr" label={t('fields.nameAr')} rules={[maxLength(t, LIMITS.NAME)]}>
                  <Input dir="rtl" />
                </Form.Item>
              </Col>
              <Col span={24}>
                <Form.Item name="familyId" label={t('products.family')}>
                  <TreeSelect
                    allowClear
                    showSearch
                    treeNodeFilterProp="title"
                    treeDefaultExpandAll
                    loading={families.isPending}
                    treeData={families.options}
                  />
                </Form.Item>
              </Col>
              <Col xs={24} md={12}>
                <Form.Item name="baseUnitId" label={t('products.unit')} rules={[requiredValue(t)]}>
                  <Select showSearch optionFilterProp="label" loading={units.isPending} options={units.options} />
                </Form.Item>
              </Col>
              <Col xs={24} md={12}>
                <Form.Item name="taxRateId" label={t('products.tax')} rules={[requiredValue(t)]}>
                  <Select loading={taxRates.isPending} options={taxRates.options} />
                </Form.Item>
              </Col>
              <Col xs={24} md={12}>
                <Form.Item
                  name="minStock"
                  label={t('products.minStock')}
                  rules={[decimalRule(t, { min: 0, maxDecimals: 3 })]}
                >
                  <DecimalInput />
                </Form.Item>
              </Col>
              {detail?.costPrice !== undefined && (
                <Col xs={24} md={12}>
                  {/* only returned to users with masterdata.cost.view; computed by the stock module (CMUP) */}
                  <Form.Item label={t('products.costPrice')} htmlFor="costPrice" extra={t('products.costPriceHelp')}>
                    <Input id="costPrice" readOnly value={formatMoney(detail.costPrice, currency, 'price')} />
                  </Form.Item>
                </Col>
              )}
              <Col xs={24} md={12}>
                <Form.Item name="trackLots" label={t('products.trackLots')} valuePropName="checked">
                  <Switch />
                </Form.Item>
              </Col>
              <Col xs={24} md={12}>
                <Form.Item name="trackExpiry" label={t('products.trackExpiry')} valuePropName="checked">
                  <Switch />
                </Form.Item>
              </Col>
              <Col span={24}>
                <Form.Item name="notes" label={t('fields.notes')} rules={[maxLength(t, LIMITS.NOTES)]}>
                  <Input.TextArea autoSize={{ minRows: 2, maxRows: 6 }} />
                </Form.Item>
              </Col>
            </Row>
          </>
        )}
      </EntityDrawer>
    </>
  )
}
