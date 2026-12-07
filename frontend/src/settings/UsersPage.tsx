import { useQueryClient } from '@tanstack/react-query'
import { App, Button, Flex, Form, Input, Select, Switch, Tag, Typography } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSession } from '../auth/session'
import { EntityDrawer } from '../crud/EntityDrawer'
import { ListPage } from '../crud/ListPage'
import { LIMITS, maxLength, required } from '../crud/rules'
import { useDrawerSelection } from '../crud/useDrawerSelection'
import { formatDateTime } from '../format/date'
import type { Language } from '../i18n'
import { errorMessage } from '../i18n/errorMessage'
import { AccessesTab } from './AccessesTab'
import { PlanUsageNote } from './PlanUsageNote'
import { TemporaryPasswordModal, type TemporaryPassword } from './TemporaryPasswordModal'
import {
  PLAN_KEY,
  USERS_KEY,
  useUserOptions,
  users,
  usersApi,
  type CreatedUser,
  type UserDetail,
  type UserListItem,
  type UserRequest,
} from './usersApi'
import { systemName } from '../i18n/systemLabels'

interface UserForm {
  fullName: string
  phone: string | null
  email: string | null
  language: Language
  owner: boolean
  active: boolean
}

/**
 * Paramètres > Utilisateurs (platform.users.manage): the users of the tenant the manager may see, a side form
 * (identity, language, owner, active) with an « Accès » tab, and the actions « Réinitialiser le mot de passe » /
 * « Débloquer ». A new user gets a temporary password, shown once (TemporaryPasswordModal); they choose their own at
 * the first login. The plan usage (« Utilisateurs : 4 / 5 ») is shown above the list.
 */
export default function UsersPage() {
  const { t } = useTranslation()
  const { modal, message } = App.useApp()
  const { me } = useSession()
  const queryClient = useQueryClient()
  const drawer = useDrawerSelection(users)
  const options = useUserOptions()
  const [companyId, setCompanyId] = useState<number | null>(null)
  const [password, setPassword] = useState<TemporaryPassword | null>(null)
  const detail = drawer.detail
  const companies = options.data?.companies ?? []

  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: USERS_KEY })
    void queryClient.invalidateQueries({ queryKey: PLAN_KEY })
  }

  async function save(values: UserForm): Promise<UserDetail | CreatedUser> {
    const body: UserRequest = {
      fullName: values.fullName,
      phone: values.phone ?? null,
      email: values.email ?? null,
      language: values.language,
      owner: values.owner,
    }
    if (detail === undefined) return usersApi.create(body)
    let saved = await users.update(detail.id, body)
    if (values.active !== saved.active) {
      saved = values.active ? await usersApi.reactivate(detail.id) : await usersApi.deactivate(detail.id)
    }
    return saved
  }

  function onSaved(saved: UserDetail | CreatedUser) {
    refresh()
    if ('temporaryPassword' in saved) {
      setPassword({
        name: saved.user.fullName,
        login: saved.user.phone ?? saved.user.email,
        password: saved.temporaryPassword,
        kind: 'created',
      })
      drawer.openEdit(saved.user.id) // stay on the new user: the « Accès » tab is next
    } else {
      queryClient.setQueryData([...USERS_KEY, 'detail', saved.id], saved)
    }
  }

  function askReset(user: UserDetail) {
    modal.confirm({
      title: t('users.actions.resetTitle', { name: user.fullName }),
      content: t('users.actions.resetText'),
      okText: t('users.actions.reset'),
      cancelText: t('common.cancel'),
      onOk: async () => {
        try {
          const { temporaryPassword } = await usersApi.resetPassword(user.id)
          refresh()
          setPassword({ name: user.fullName, login: user.phone ?? user.email, password: temporaryPassword, kind: 'reset' })
        } catch (error) {
          void message.error(errorMessage(t, error))
        }
      },
    })
  }

  async function unlock(user: UserDetail) {
    try {
      queryClient.setQueryData([...USERS_KEY, 'detail', user.id], await usersApi.unlock(user.id))
      refresh()
      void message.success(t('users.actions.unlocked'))
    } catch (error) {
      void message.error(errorMessage(t, error))
    }
  }

  const readOnly = detail !== undefined && !detail.manageable

  return (
    <>
      <ListPage<UserListItem>
        title={t('users.title')}
        queryKey={USERS_KEY}
        fetchList={users.fetchList}
        paged={false}
        editPermission="platform.users.manage"
        newLabel={t('users.new')}
        onNew={drawer.openNew}
        onOpen={(row) => drawer.openEdit(row.id)}
        rowLabel={(row) => row.fullName}
        statusLabelKey="users.status"
        searchPlaceholder={t('users.search')}
        note={<PlanUsageNote resource="users" />}
        filters={{ companyId }}
        filtersNode={
          companies.length > 1 && (
            <Select<number>
              allowClear
              style={{ width: 240 }}
              aria-label={t('users.accesses.company')}
              placeholder={t('users.allCompanies')}
              value={companyId ?? undefined}
              onChange={(value) => setCompanyId(value ?? null)}
              options={companies.map((c) => ({ value: c.id, label: c.name }))}
            />
          )
        }
        columns={[
          {
            key: 'fullName',
            title: t('users.fields.fullName'),
            render: (_v, row) => (
              <Flex gap={4} wrap align="center">
                <span>{row.fullName}</span>
                {row.owner && <Tag color="gold">{t('users.tags.owner')}</Tag>}
                {row.locked && <Tag color="red">{t('users.tags.locked')}</Tag>}
                {row.mustChangePassword && <Tag color="blue">{t('users.tags.mustChangePassword')}</Tag>}
              </Flex>
            ),
          },
          { key: 'phone', title: t('users.fields.phone'), render: (_v, row) => <span dir="ltr">{row.phone}</span> },
          { key: 'email', title: t('users.fields.email'), dataIndex: 'email' },
          {
            key: 'accesses',
            title: t('users.accesses.tab'),
            render: (_v, row) =>
              row.accesses.length === 0 ? (
                <Typography.Text type="secondary">{t('users.accesses.none')}</Typography.Text>
              ) : (
                <Flex vertical>
                  {row.accesses.map((a) => (
                    <span key={a.id}>
                      {systemName('role', a.roleName)} · {a.depotCode ?? t('users.accesses.allDepots')}
                      {companies.length > 1 ? ` · ${a.companyName}` : ''}
                    </span>
                  ))}
                </Flex>
              ),
          },
          {
            key: 'lastLoginAt',
            title: t('users.fields.lastLoginAt'),
            render: (_v, row) => (row.lastLoginAt === null ? '—' : formatDateTime(row.lastLoginAt)),
          },
          {
            key: 'active',
            title: t('common.status'),
            width: 110,
            render: (_v, row) =>
              row.active ? <Tag color="green">{t('common.active')}</Tag> : <Tag>{t('users.inactive')}</Tag>,
          },
        ]}
      />
      <EntityDrawer<UserForm, UserDetail | CreatedUser>
        open={drawer.open}
        onClose={drawer.close}
        formKey={drawer.formKey}
        title={detail ? detail.fullName : t('users.new')}
        loading={drawer.loading}
        loadError={drawer.loadError}
        readOnly={readOnly}
        width={680}
        initialValues={
          detail
            ? {
                fullName: detail.fullName,
                phone: detail.phone,
                email: detail.email,
                language: detail.language,
                owner: detail.owner,
                active: detail.active,
              }
            : { language: 'fr', owner: false, active: true }
        }
        save={save}
        onSaved={onSaved}
        formTabLabel={t('users.identity')}
        extraTabs={[
          {
            key: 'accesses',
            label: t('users.accesses.tab'),
            disabled: detail === undefined,
            children: detail && <AccessesTab user={detail} readOnly={detail.owner && !me.user.owner} />,
          },
        ]}
        footerNote={
          detail && (
            <Flex gap={8} wrap>
              {readOnly && <Typography.Text type="secondary">{t('users.notManageable')}</Typography.Text>}
              <Button onClick={() => askReset(detail)} disabled={readOnly || detail.self}>
                {t('users.actions.reset')}
              </Button>
              {detail.locked && (
                <Button onClick={() => void unlock(detail)} disabled={readOnly}>
                  {t('users.actions.unlock')}
                </Button>
              )}
            </Flex>
          )
        }
      >
        {() => (
          <>
            <Form.Item name="fullName" label={t('users.fields.fullName')} rules={[required(t), maxLength(t, LIMITS.NAME)]}>
              <Input autoFocus />
            </Form.Item>
            <Form.Item
              name="phone"
              label={t('users.fields.phone')}
              extra={t('users.fields.loginHelp')}
              dependencies={['email']}
              rules={[
                maxLength(t, LIMITS.CODE),
                ({ getFieldValue }) => ({
                  validator: (_, value?: string | null) =>
                    (value ?? '').trim() !== '' || ((getFieldValue('email') as string | null) ?? '').trim() !== ''
                      ? Promise.resolve()
                      : Promise.reject(new Error(t('users.fields.loginRequired'))),
                }),
              ]}
            >
              <Input inputMode="tel" dir="ltr" placeholder="0550 12 34 56" />
            </Form.Item>
            <Form.Item
              name="email"
              label={t('users.fields.email')}
              rules={[maxLength(t, LIMITS.TEXT), { type: 'email', message: t('validation.email') }]}
            >
              <Input inputMode="email" dir="ltr" />
            </Form.Item>
            <Form.Item name="language" label={t('users.fields.language')} rules={[required(t)]}>
              <Select
                options={[
                  { value: 'fr', label: t('language.fr') },
                  { value: 'en', label: t('language.en') },
                  { value: 'ar', label: t('language.ar') },
                ]}
              />
            </Form.Item>
            <Form.Item
              name="owner"
              label={t('users.fields.owner')}
              valuePropName="checked"
              extra={t('users.fields.ownerHelp')}
            >
              <Switch disabled={!me.user.owner} />
            </Form.Item>
            {detail !== undefined && (
              <Form.Item
                name="active"
                label={t('users.fields.active')}
                valuePropName="checked"
                extra={detail.self ? t('users.fields.activeSelf') : t('users.fields.activeHelp')}
              >
                <Switch disabled={detail.self} />
              </Form.Item>
            )}
          </>
        )}
      </EntityDrawer>
      <TemporaryPasswordModal value={password} onClose={() => setPassword(null)} />
    </>
  )
}
