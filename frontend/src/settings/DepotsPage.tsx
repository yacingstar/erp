import { AutoComplete, Form, Input } from 'antd'
import { useTranslation } from 'react-i18next'
import { useSession } from '../auth/session'
import { EntityDrawer } from '../crud/EntityDrawer'
import { activeColumn } from '../crud/activeColumn'
import { ListPage } from '../crud/ListPage'
import { LIMITS, maxLength, required } from '../crud/rules'
import { useDrawerSelection } from '../crud/useDrawerSelection'
import { depots } from '../masterdata/api'
import type { DepotRow } from '../masterdata/types'
import { WILAYA_OPTIONS } from '../masterdata/wilayas'
import { PlanUsageNote } from './PlanUsageNote'
import { PLAN_KEY } from './usersApi'
import { useQueryClient } from '@tanstack/react-query'
import { systemName } from '../i18n/systemLabels'

interface DepotForm {
  code: string
  name: string
  address: string | null
  wilaya: string | null
  phone: string | null
}

/**
 * Dépôts: the stores / warehouses of the company (they hold the stock). The last active depot can't be archived
 * (LAST_ACTIVE_DEPOT, shown by the list). The plan usage (« Dépôts : 2 / 3 », all companies of the tenant) is shown
 * above the list; creating or unarchiving a depot over the limit is refused (PLAN_LIMIT_REACHED). Needs
 * platform.settings.edit.
 */
export default function DepotsPage() {
  const { t } = useTranslation()
  const { hasPermission } = useSession()
  const drawer = useDrawerSelection(depots)
  const queryClient = useQueryClient()
  const depotArchive = depots.useArchiveActions()
  // the plan usage counts active depots: refresh it after every change
  const refreshPlan = () => void queryClient.invalidateQueries({ queryKey: PLAN_KEY })
  const archive = {
    ...depotArchive,
    archive: async (id: number) => {
      await depotArchive.archive(id)
      refreshPlan()
    },
    unarchive: async (id: number) => {
      await depotArchive.unarchive(id)
      refreshPlan()
    },
  }

  return (
    <>
      <ListPage<DepotRow>
        title={t('depots.title')}
        queryKey={depots.key}
        fetchList={depots.fetchList}
        paged={false}
        editPermission="platform.settings.edit"
        newLabel={t('depots.new')}
        onNew={drawer.openNew}
        onOpen={(row) => drawer.openEdit(row.id)}
        archive={archive}
        rowLabel={(row) => systemName('depot', row.name, row.code)}
        note={<PlanUsageNote resource="depots" />}
        columns={[
          { key: 'code', title: t('fields.code'), dataIndex: 'code' },
          { key: 'name', title: t('fields.name'), dataIndex: 'name', render: (name: string, row) => systemName('depot', name, row.code) },
          { key: 'wilaya', title: t('fields.wilaya'), dataIndex: 'wilaya' },
          { key: 'phone', title: t('fields.phone'), dataIndex: 'phone' },
          activeColumn(t),
        ]}
      />
      <EntityDrawer<DepotForm, DepotRow>
        open={drawer.open}
        onClose={drawer.close}
        formKey={drawer.formKey}
        title={drawer.isEdit ? t('depots.edit') : t('depots.new')}
        loading={drawer.loading}
        loadError={drawer.loadError}
        readOnly={!hasPermission('platform.settings.edit')}
        initialValues={drawer.detail ?? {}}
        save={(values) => (drawer.detail ? depots.update(drawer.detail.id, values) : depots.create(values))}
        onSaved={() => {
          void archive.refresh()
          refreshPlan()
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
            <Form.Item name="address" label={t('fields.address')} rules={[maxLength(t, LIMITS.TEXT)]}>
              <Input.TextArea autoSize={{ minRows: 2, maxRows: 4 }} />
            </Form.Item>
            <Form.Item name="wilaya" label={t('fields.wilaya')} rules={[maxLength(t, LIMITS.NAME)]}>
              <AutoComplete
                allowClear
                options={WILAYA_OPTIONS}
                filterOption={(input, option) => (option?.label ?? '').toLowerCase().includes(input.toLowerCase())}
              />
            </Form.Item>
            <Form.Item name="phone" label={t('fields.phone')} rules={[maxLength(t, LIMITS.CODE)]}>
              <Input inputMode="tel" />
            </Form.Item>
          </>
        )}
      </EntityDrawer>
    </>
  )
}
