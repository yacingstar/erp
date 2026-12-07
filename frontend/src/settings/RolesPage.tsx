import { Alert, Button, Flex, Form, Input, Tag } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { EntityDrawer } from '../crud/EntityDrawer'
import { activeColumn } from '../crud/activeColumn'
import { ListPage } from '../crud/ListPage'
import { LIMITS, maxLength, required } from '../crud/rules'
import { useDrawerSelection } from '../crud/useDrawerSelection'
import { PermissionChecklist } from './PermissionChecklist'
import { roles, type Role, type RoleRequest } from './usersApi'
import { systemName } from '../i18n/systemLabels'

/**
 * Paramètres > Rôles (platform.users.manage): the ready-made roles (Propriétaire, Gérant, Caissier…: read-only,
 * « Dupliquer » makes an editable copy) and the custom roles of the tenant (create, edit, archive when nobody has it).
 * Changing a role's permissions logs out every user who has it (server side): they log in again with the new rights.
 */
export default function RolesPage() {
  const { t } = useTranslation()
  const drawer = useDrawerSelection(roles)
  const archive = roles.useArchiveActions()
  // « Dupliquer »: a new role prefilled from another one (a counter makes each copy a new form)
  const [copy, setCopy] = useState<{ values: RoleRequest; n: number } | null>(null)
  const detail = drawer.isEdit ? drawer.detail : undefined
  const system = detail?.system === true

  function duplicate(role: Role) {
    setCopy((previous) => ({
      values: { name: t('roles.copyName', { name: role.system ? systemName('role', role.name) : role.name }), permissions: role.permissions },
      n: (previous?.n ?? 0) + 1,
    }))
    drawer.openNew()
  }

  return (
    <>
      <ListPage<Role>
        title={t('roles.title')}
        queryKey={roles.key}
        fetchList={roles.fetchList}
        paged={false}
        searchable={false}
        editPermission="platform.users.manage"
        newLabel={t('roles.new')}
        onNew={() => {
          setCopy(null)
          drawer.openNew()
        }}
        onOpen={(row) => drawer.openEdit(row.id)}
        rowLabel={(row) => (row.system ? systemName('role', row.name) : row.name)}
        note={<Alert type="info" showIcon title={t('roles.note')} />}
        archive={{ ...archive, allowed: (row) => !row.system }}
        columns={[
          {
            key: 'name',
            title: t('fields.name'),
            render: (_v, row) => (
              <Flex gap={6} align="center">
                {row.system ? systemName('role', row.name) : row.name}
                {row.system ? <Tag color="blue">{t('roles.system')}</Tag> : <Tag>{t('roles.custom')}</Tag>}
              </Flex>
            ),
          },
          { key: 'permissions', title: t('roles.permissions'), render: (_v, row) => row.permissions.length },
          { key: 'users', title: t('roles.users'), render: (_v, row) => row.userCount },
          activeColumn(t),
          {
            key: 'duplicate',
            width: 110,
            render: (_v, row) => (
              <Button
                size="small"
                type="link"
                onClick={(event) => {
                  event.stopPropagation()
                  duplicate(row)
                }}
              >
                {t('roles.duplicate')}
              </Button>
            ),
          },
        ]}
      />
      <EntityDrawer<RoleRequest, Role>
        open={drawer.open}
        onClose={drawer.close}
        formKey={drawer.isEdit ? drawer.formKey : `new-${copy?.n ?? 0}`}
        title={detail ? (detail.system ? systemName('role', detail.name) : detail.name) : t('roles.new')}
        loading={drawer.loading}
        loadError={drawer.loadError}
        readOnly={system}
        width={720}
        initialValues={detail ? { name: detail.system ? systemName('role', detail.name) : detail.name, permissions: detail.permissions } : (copy?.values ?? { permissions: [] })}
        save={(values) => (detail ? roles.update(detail.id, values) : roles.create(values))}
        onSaved={(saved) => {
          void archive.refresh()
          drawer.openEdit(saved.id)
        }}
        footerNote={
          detail && (
            <Flex vertical gap={8}>
              {system && <Alert type="info" showIcon title={t('roles.systemReadOnly')} />}
              {!system && detail.userCount > 0 && (
                <Alert type="warning" showIcon title={t('roles.usersWarning', { count: detail.userCount })} />
              )}
              <Button onClick={() => duplicate(detail)} style={{ alignSelf: 'flex-start' }}>
                {t('roles.duplicate')}
              </Button>
            </Flex>
          )
        }
      >
        {() => (
          <>
            <Form.Item name="name" label={t('fields.name')} rules={[required(t), maxLength(t, LIMITS.NAME)]}>
              <Input autoFocus />
            </Form.Item>
            <Form.Item name="permissions" label={t('roles.permissions')}>
              <PermissionChecklist disabled={system} />
            </Form.Item>
          </>
        )}
      </EntityDrawer>
    </>
  )
}
