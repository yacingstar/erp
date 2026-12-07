import { useQueryClient } from '@tanstack/react-query'
import { Button, Select } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useNavigate } from 'react-router'
import { useSession } from '../auth/session'
import { EntityDrawer } from '../crud/EntityDrawer'
import { activeColumn } from '../crud/activeColumn'
import { ListPage } from '../crud/ListPage'
import { useDrawerSelection } from '../crud/useDrawerSelection'
import { formatMoney } from '../format/number'
import { statementPath } from '../payments/api'
import { OpeningBalanceTab } from '../payments/OpeningBalanceTab'
import { customers, suppliers } from './api'
import { ImportButton } from './import/ImportButton'
import { usePriceLevelOptions } from './options'
import { PartnerFormFields, type PartnerFormValues } from './PartnerFormFields'
import type { CustomerDetail, CustomerRequest, PartnerListItem, SupplierRequest } from './types'
import { WILAYA_OPTIONS } from './wilayas'
import { systemName } from '../i18n/systemLabels'

/** The code of the customer used for counter sales: it can't be archived and its code can't change. */
const COUNTER_CODE = 'COMPTOIR'

const NEW_CUSTOMER: PartnerFormValues = { code: '', name: '', taxRegime: 'NORMAL', tvaExempt: false, paymentTermsDays: 0 }
const NEW_SUPPLIER: PartnerFormValues = { code: '', name: '', paymentTermsDays: 0 }

/**
 * Clients and Fournisseurs: the same screen, the supplier one without the sales terms (tax regime, price level,
 * credit limit). List with filters (wilaya, and price level for customers), side form, import.
 */
export function PartnersPage({ kind }: { kind: 'customer' | 'supplier' }) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const { me, hasPermission } = useSession()
  const isCustomer = kind === 'customer'
  const crud = isCustomer ? customers : suppliers
  const drawer = useDrawerSelection(crud)
  const archive = crud.useArchiveActions()
  const levels = usePriceLevelOptions()
  const [wilaya, setWilaya] = useState<string>()
  const [priceLevelId, setPriceLevelId] = useState<number>()
  const currency = me.currentCompany?.currency ?? 'DZD'
  const levelName = (id: number | null) => levels.options.find((level) => level.value === id)?.label ?? ''
  const detail = drawer.detail
  const isCounter = isCustomer && (detail as CustomerDetail | undefined)?.counterCustomer === true
  const navigate = useNavigate()
  const partnerType = isCustomer ? 'CUSTOMER' : 'SUPPLIER'
  // payments (report 21): the opening balance tab and the statement, for users who may see them
  const canSeeOpening = hasPermission('payments.view') || hasPermission('treasury.view')
  const editedId = drawer.isEdit ? detail?.id : undefined

  return (
    <>
      <ListPage<PartnerListItem>
        title={t(isCustomer ? 'customers.title' : 'suppliers.title')}
        queryKey={crud.key}
        fetchList={crud.fetchList}
        editPermission="masterdata.edit"
        searchPlaceholder={t('partner.searchPlaceholder')}
        filters={isCustomer ? { wilaya, priceLevelId } : { wilaya }}
        filtersNode={
          <>
            <Select
              allowClear
              showSearch
              style={{ width: 180 }}
              placeholder={t('fields.wilaya')}
              aria-label={t('fields.wilaya')}
              options={WILAYA_OPTIONS}
              value={wilaya}
              onChange={setWilaya}
            />
            {isCustomer && (
              <Select
                allowClear
                style={{ width: 180 }}
                placeholder={t('customers.priceLevel')}
                aria-label={t('customers.priceLevel')}
                options={levels.options}
                value={priceLevelId}
                onChange={setPriceLevelId}
              />
            )}
          </>
        }
        toolbarExtra={<ImportButton type={isCustomer ? 'customers' : 'suppliers'} />}
        newLabel={t(isCustomer ? 'customers.new' : 'suppliers.new')}
        onNew={drawer.openNew}
        onOpen={(row) => drawer.openEdit(row.id)}
        archive={{ ...archive, allowed: (row) => !(isCustomer && row.code === COUNTER_CODE) }}
        rowLabel={(row) => systemName('customer', row.name, row.code)}
        columns={[
          { key: 'code', title: t('fields.code'), dataIndex: 'code', sorter: true },
          { key: 'name', title: t('partner.name'), dataIndex: 'name', sorter: true, render: (name: string, row) => systemName('customer', name, row.code) },
          { key: 'phone', title: t('fields.phone'), dataIndex: 'phone' },
          { key: 'wilaya', title: t('fields.wilaya'), dataIndex: 'wilaya', sorter: true },
          ...(isCustomer
            ? [
                {
                  key: 'priceLevel',
                  title: t('customers.priceLevel'),
                  dataIndex: 'priceLevelId',
                  render: (id: number | null) => levelName(id),
                },
                {
                  key: 'creditLimit',
                  title: t('customers.creditLimit'),
                  dataIndex: 'creditLimit',
                  align: 'end' as const,
                  render: (limit: number | null) => (limit === null ? t('customers.noLimit') : formatMoney(limit, currency)),
                },
              ]
            : []),
          activeColumn(t),
        ]}
      />
      <EntityDrawer<PartnerFormValues, unknown>
        open={drawer.open}
        onClose={drawer.close}
        formKey={drawer.formKey}
        title={t(
          drawer.isEdit
            ? isCustomer ? 'customers.edit' : 'suppliers.edit'
            : isCustomer ? 'customers.new' : 'suppliers.new',
        )}
        width={720}
        extraTabs={
          canSeeOpening && !isCounter
            ? [
                {
                  key: 'opening',
                  label: t('payments.opening.tab'),
                  disabled: editedId === undefined,
                  children: editedId === undefined ? null : <OpeningBalanceTab partnerType={partnerType} partnerId={editedId} />,
                },
              ]
            : undefined
        }
        footerNote={
          editedId !== undefined && hasPermission('payments.view') ? (
            <div>
              <Button onClick={() => void navigate(statementPath(partnerType, editedId))}>{t('payments.statement.button')}</Button>
            </div>
          ) : undefined
        }
        loading={drawer.loading}
        loadError={drawer.loadError}
        readOnly={!hasPermission('masterdata.edit')}
        initialValues={detail ?? (isCustomer ? NEW_CUSTOMER : NEW_SUPPLIER)}
        save={(values) => {
          if (isCustomer) {
            const body: CustomerRequest = { ...values }
            // PUT with the version of the loaded row (V22)
            return detail ? customers.update(detail.id, { ...body, version: detail.version }) : customers.create(body)
          }
          const { taxRegime: _t, tvaExempt: _e, priceLevelId: _p, creditLimit: _c, ...rest } = values
          const body: SupplierRequest = rest
          return detail ? suppliers.update(detail.id, { ...body, version: detail.version }) : suppliers.create(body)
        }}
        onReload={() => queryClient.invalidateQueries({ queryKey: (isCustomer ? customers : suppliers).key })}
        onSaved={() => {
          void archive.refresh()
          drawer.close()
        }}
      >
        {() => <PartnerFormFields customer={isCustomer} codeLocked={isCounter} />}
      </EntityDrawer>
    </>
  )
}
