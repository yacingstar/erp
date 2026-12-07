import { useQueryClient } from '@tanstack/react-query'
import { Alert, App, Button, Flex, Form, Modal, Select, Table, Typography } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { errorMessage } from '../i18n/errorMessage'
import {
  PLAN_KEY,
  USERS_KEY,
  useUserOptions,
  usersApi,
  type AccessRequest,
  type UserAccess,
  type UserDetail,
} from './usersApi'
import { codeAndName, systemName } from '../i18n/systemLabels'

/** "All depots" in the depot select (the API's depotId null). */
const ALL_DEPOTS = 0

interface AccessForm {
  companyId: number
  depotId: number
  roleId: number
}

/**
 * The "Accès" tab of a user: one row per (company, depot or « tous les dépôts », role). Only the companies the manager
 * may manage are offered (GET /settings/users/options). Each change ends the user's sessions on the server: the user
 * logs in again and gets the new rights.
 */
export function AccessesTab({ user, readOnly }: { user: UserDetail; readOnly: boolean }) {
  const { t } = useTranslation()
  const { modal, message } = App.useApp()
  const queryClient = useQueryClient()
  const options = useUserOptions()
  const [editing, setEditing] = useState<UserAccess | 'new' | null>(null)

  const companies = options.data?.companies ?? []
  const manageable = (companyId: number) => companies.some((c) => c.id === companyId)

  function show(detail: UserDetail) {
    queryClient.setQueryData([...USERS_KEY, 'detail', detail.id], detail)
    void queryClient.invalidateQueries({ queryKey: [...USERS_KEY, 'list'] })
    void queryClient.invalidateQueries({ queryKey: PLAN_KEY })
  }

  function remove(access: UserAccess) {
    modal.confirm({
      title: t('users.accesses.removeTitle'),
      content: t('users.accesses.removeText', { company: access.companyName, role: systemName('role', access.roleName) }),
      okText: t('users.accesses.remove'),
      okButtonProps: { danger: true },
      cancelText: t('common.cancel'),
      onOk: async () => {
        try {
          show(await usersApi.removeAccess(user.id, access.id))
          void message.success(t('users.accesses.saved'))
        } catch (error) {
          void message.error(errorMessage(t, error))
        }
      },
    })
  }

  return (
    <Flex vertical gap={12}>
      {user.owner && <Alert type="info" showIcon title={t('users.accesses.ownerNote')} />}
      <Typography.Text type="secondary">{t('users.accesses.sessionsNote')}</Typography.Text>
      <Table<UserAccess>
        rowKey="id"
        size="small"
        pagination={false}
        dataSource={user.accesses}
        locale={{ emptyText: t('users.accesses.empty') }}
        columns={[
          { key: 'company', title: t('users.accesses.company'), dataIndex: 'companyName' },
          {
            key: 'depot',
            title: t('users.accesses.depot'),
            render: (_v, a) => (a.depotId === null ? t('users.accesses.allDepots') : codeAndName('depot', { code: a.depotCode ?? '', name: a.depotName ?? '' })),
          },
          { key: 'role', title: t('users.accesses.role'), dataIndex: 'roleName', render: (name: string) => systemName('role', name) },
          {
            key: 'actions',
            width: 160,
            render: (_v, a) =>
              readOnly || !manageable(a.companyId) ? null : (
                <Flex gap={4}>
                  <Button size="small" type="link" onClick={() => setEditing(a)}>
                    {t('users.accesses.edit')}
                  </Button>
                  <Button size="small" type="link" danger onClick={() => remove(a)}>
                    {t('users.accesses.remove')}
                  </Button>
                </Flex>
              ),
          },
        ]}
      />
      {!readOnly && (
        <Button onClick={() => setEditing('new')} disabled={companies.length === 0}>
          {t('users.accesses.add')}
        </Button>
      )}
      {editing !== null && (
        <AccessModal
          userId={user.id}
          access={editing === 'new' ? null : editing}
          onClose={() => setEditing(null)}
          onSaved={(detail) => {
            show(detail)
            setEditing(null)
            void message.success(t('users.accesses.saved'))
          }}
        />
      )}
    </Flex>
  )
}

function AccessModal({
  userId,
  access,
  onClose,
  onSaved,
}: {
  userId: number
  access: UserAccess | null
  onClose: () => void
  onSaved: (detail: UserDetail) => void
}) {
  const { t } = useTranslation()
  const [form] = Form.useForm<AccessForm>()
  const options = useUserOptions()
  const [saving, setSaving] = useState(false)
  const [alert, setAlert] = useState<string | null>(null)
  const companies = options.data?.companies ?? []
  const roles = options.data?.roles ?? []
  const companyId = Form.useWatch('companyId', form) as number | undefined
  const depots = companies.find((c) => c.id === companyId)?.depots ?? []

  async function submit(values: AccessForm) {
    const body: AccessRequest = {
      companyId: values.companyId,
      depotId: values.depotId === ALL_DEPOTS ? null : values.depotId,
      roleId: values.roleId,
    }
    setSaving(true)
    setAlert(null)
    try {
      onSaved(access === null ? await usersApi.addAccess(userId, body) : await usersApi.updateAccess(userId, access.id, body))
    } catch (error) {
      setAlert(errorMessage(t, error))
    } finally {
      setSaving(false)
    }
  }

  return (
    <Modal
      open
      title={t(access === null ? 'users.accesses.add' : 'users.accesses.edit')}
      onCancel={onClose}
      onOk={() => form.submit()}
      okText={t('common.save')}
      cancelText={t('common.cancel')}
      confirmLoading={saving}
      destroyOnHidden
    >
      {alert !== null && <Alert type="error" showIcon title={alert} style={{ marginBottom: 16 }} />}
      <Form<AccessForm>
        form={form}
        layout="vertical"
        initialValues={
          access === null
            ? { companyId: companies.length === 1 ? companies[0].id : undefined, depotId: ALL_DEPOTS }
            : { companyId: access.companyId, depotId: access.depotId ?? ALL_DEPOTS, roleId: access.roleId }
        }
        onValuesChange={(changed: Partial<AccessForm>) => {
          if (changed.companyId !== undefined) form.setFieldValue('depotId', ALL_DEPOTS)
        }}
        onFinish={(values) => void submit(values)}
      >
        <Form.Item name="companyId" label={t('users.accesses.company')} rules={[{ required: true, message: t('validation.required') }]}>
          <Select options={companies.map((c) => ({ value: c.id, label: c.name }))} />
        </Form.Item>
        <Form.Item name="depotId" label={t('users.accesses.depot')} rules={[{ required: true, message: t('validation.required') }]}>
          <Select
            options={[
              { value: ALL_DEPOTS, label: t('users.accesses.allDepots') },
              ...depots.map((d) => ({ value: d.id, label: codeAndName('depot', d) })),
            ]}
          />
        </Form.Item>
        <Form.Item name="roleId" label={t('users.accesses.role')} rules={[{ required: true, message: t('validation.required') }]}>
          <Select
            showSearch
            optionFilterProp="label"
            options={roles.map((r) => ({ value: r.id, label: r.system ? `${systemName('role', r.name)} (${t('roles.systemShort')})` : r.name }))}
          />
        </Form.Item>
      </Form>
    </Modal>
  )
}
