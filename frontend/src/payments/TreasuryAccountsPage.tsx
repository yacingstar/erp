import { useQueryClient } from '@tanstack/react-query'
import { Col, Form, Input, Row, Select, Tag, type FormInstance } from 'antd'
import { useTranslation } from 'react-i18next'
import { useSession } from '../auth/session'
import { activeColumn } from '../crud/activeColumn'
import { EntityDrawer } from '../crud/EntityDrawer'
import { ListPage } from '../crud/ListPage'
import { LIMITS, maxLength, required } from '../crud/rules'
import { useDrawerSelection } from '../crud/useDrawerSelection'
import { DepotSelect } from '../documents/fields'
import { formatMoney } from '../format/number'
import { TREASURY_KEY, treasuryAccounts } from './api'
import type { AccountKind, TreasuryAccount, TreasuryAccountRequest } from './types'
import { systemName } from '../i18n/systemLabels'

const KINDS: AccountKind[] = ['CASH', 'BANK', 'CCP']
const half = { xs: 24, md: 12 } as const
const NEW_ACCOUNT: TreasuryAccountRequest = { code: '', name: '', kind: 'BANK' }

/**
 * Paiements > Comptes de trésorerie (treasury.view; edit: treasury.edit): cash boxes (a depot required), bank and
 * CCP accounts, with their balance (sum of the movements). Archive refused while a cash session is open or the
 * balance is not 0 (the server says why). The kind never changes.
 */
export default function TreasuryAccountsPage() {
  const { t } = useTranslation()
  const { me, hasPermission } = useSession()
  const queryClient = useQueryClient()
  const drawer = useDrawerSelection(treasuryAccounts)
  const archive = treasuryAccounts.useArchiveActions()
  const currency = me.currentCompany?.currency ?? 'DZD'
  const detail = drawer.detail

  return (
    <>
      <ListPage<TreasuryAccount>
        title={t('payments.accounts.title')}
        queryKey={treasuryAccounts.key}
        fetchList={treasuryAccounts.fetchList}
        editPermission="treasury.edit"
        paged={false}
        searchable={false}
        newLabel={t('payments.accounts.new')}
        onNew={drawer.openNew}
        onOpen={(row) => drawer.openEdit(row.id)}
        archive={{
          ...archive,
          archive: async (id) => {
            await archive.archive(id)
            void queryClient.invalidateQueries({ queryKey: TREASURY_KEY })
          },
        }}
        rowLabel={(row) => systemName('account', row.name, row.code)}
        columns={[
          { key: 'code', title: t('fields.code'), dataIndex: 'code' },
          { key: 'name', title: t('fields.name'), dataIndex: 'name', render: (name: string, row) => systemName('account', name, row.code) },
          { key: 'kind', title: t('payments.accounts.kind'), render: (_v, a) => <Tag>{t(`payments.accounts.kinds.${a.kind}`)}</Tag> },
          { key: 'depot', title: t('documents.fields.depot'), dataIndex: 'depotCode' },
          { key: 'bank', title: t('payments.accounts.bankName'), render: (_v, a) => [a.bankName, a.accountNumber].filter(Boolean).join(' · ') },
          {
            key: 'session',
            title: t('payments.cash.session'),
            render: (_v, a) => (a.kind !== 'CASH' ? '' : a.openSessionId !== undefined ? <Tag color="green">{t('payments.cash.statusOpen')}</Tag> : <Tag>{t('payments.cash.statusClosed')}</Tag>),
          },
          { key: 'balance', title: t('payments.cash.balance'), align: 'end', render: (_v, a) => formatMoney(a.balance, a.currency ?? currency) },
          activeColumn(t),
        ]}
      />
      <EntityDrawer<TreasuryAccountRequest, unknown>
        open={drawer.open}
        onClose={drawer.close}
        formKey={drawer.formKey}
        title={t(drawer.isEdit ? 'payments.accounts.edit' : 'payments.accounts.new')}
        loading={drawer.loading}
        loadError={drawer.loadError}
        readOnly={!hasPermission('treasury.edit')}
        initialValues={detail ?? NEW_ACCOUNT}
        save={(values) => {
          const body: TreasuryAccountRequest = {
            code: values.code,
            name: values.name,
            kind: detail?.kind ?? values.kind,
            depotId: values.depotId ?? null,
            bankName: values.bankName ?? null,
            accountNumber: values.accountNumber ?? null,
          }
          return detail ? treasuryAccounts.update(detail.id, body) : treasuryAccounts.create(body)
        }}
        onSaved={() => {
          void archive.refresh()
          void queryClient.invalidateQueries({ queryKey: TREASURY_KEY })
          drawer.close()
        }}
      >
        {(form) => <AccountFields form={form} locked={detail !== undefined} />}
      </EntityDrawer>
    </>
  )
}

function AccountFields({ form, locked }: { form: FormInstance<TreasuryAccountRequest>; locked: boolean }) {
  const { t } = useTranslation()
  const kind = Form.useWatch('kind', form) as AccountKind | undefined
  return (
    <Row gutter={16}>
      <Col {...half}>
        <Form.Item name="code" label={t('fields.code')} rules={[required(t), maxLength(t, LIMITS.CODE)]}>
          <Input autoFocus />
        </Form.Item>
      </Col>
      <Col {...half}>
        <Form.Item name="name" label={t('fields.name')} rules={[required(t), maxLength(t, LIMITS.NAME)]}>
          <Input />
        </Form.Item>
      </Col>
      <Col {...half}>
        <Form.Item name="kind" label={t('payments.accounts.kind')} rules={[{ required: true, message: t('validation.required') }]} extra={locked ? t('payments.accounts.kindLocked') : undefined}>
          <Select disabled={locked} options={KINDS.map((k) => ({ value: k, label: t(`payments.accounts.kinds.${k}`) }))} />
        </Form.Item>
      </Col>
      <Col {...half}>
        <Form.Item
          name="depotId"
          label={t('documents.fields.depot')}
          rules={kind === 'CASH' ? [{ required: true, message: t('validation.required') }] : []}
          extra={kind === 'CASH' ? t('payments.accounts.depotRequired') : undefined}
        >
          <DepotSelect allowClear={kind !== 'CASH'} />
        </Form.Item>
      </Col>
      {kind !== 'CASH' && (
        <>
          <Col {...half}>
            <Form.Item name="bankName" label={t('payments.accounts.bankName')} rules={[maxLength(t, LIMITS.NAME)]}>
              <Input />
            </Form.Item>
          </Col>
          <Col {...half}>
            <Form.Item name="accountNumber" label={t('payments.accounts.accountNumber')} rules={[maxLength(t, LIMITS.CODE)]}>
              <Input />
            </Form.Item>
          </Col>
        </>
      )}
    </Row>
  )
}
