import { Alert, App, Button, Flex, Form, Input, Table, Tag, Typography } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { DecimalInput } from '../components/DecimalInput'
import { applyServerError } from '../crud/formErrors'
import { decimalRule, LIMITS, maxLength, required } from '../crud/rules'
import { errorMessage } from '../i18n/errorMessage'
import { formatQuantity } from '../format/number'
import { usePackagingMutations } from './api'
import type { Packaging } from './types'
import { unitCode } from '../i18n/systemLabels'

interface PackagingForm {
  name: string
  qtyPerPackage: number | null
  barcode: string | null
}

/** A row being added has no id yet. */
const NEW_ROW = 0

interface PackagingsTabProps {
  productId: number
  /** the packagings of the product (active and archived), from the product detail */
  packagings: Packaging[]
  baseUnitCode: string
  canEdit: boolean
}

/**
 * Conditionnements of a product (carton, palette...): name, quantity of base units per packaging, barcode.
 * Edited inline in the table: "Modifier" turns a row into inputs, "Ajouter" adds a row at the top. Every change
 * is saved at once (its own request), independently of the product's general tab. Archive, never delete.
 */
export function PackagingsTab({ productId, packagings, baseUnitCode, canEdit }: PackagingsTabProps) {
  const { t } = useTranslation()
  const { modal, message } = App.useApp()
  const mutations = usePackagingMutations(productId)
  const [form] = Form.useForm<PackagingForm>()
  const [editingId, setEditingId] = useState<number | null>(null)
  const [alertText, setAlertText] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)

  function startEdit(row: Packaging | null) {
    setAlertText(null)
    form.resetFields()
    form.setFieldsValue(
      row === null
        ? { name: '', qtyPerPackage: null, barcode: null }
        : { name: row.name, qtyPerPackage: row.qtyPerPackage, barcode: row.barcode },
    )
    setEditingId(row === null ? NEW_ROW : row.id)
  }

  async function save() {
    let values: PackagingForm
    try {
      values = await form.validateFields()
    } catch {
      return // the fields show their own errors
    }
    const body = { name: values.name, qtyPerPackage: values.qtyPerPackage as number, barcode: values.barcode }
    setSaving(true)
    try {
      if (editingId === NEW_ROW) await mutations.create.mutateAsync(body)
      else await mutations.update.mutateAsync({ id: editingId as number, body })
      void message.success(t('drawer.saved'))
      setEditingId(null)
      setAlertText(null)
    } catch (error) {
      setAlertText(applyServerError(form, t, error))
    } finally {
      setSaving(false)
    }
  }

  function confirmArchive(row: Packaging) {
    const archiving = row.active
    modal.confirm({
      title: t(archiving ? 'list.archiveTitle' : 'list.unarchiveTitle', { name: row.name }),
      content: t(archiving ? 'packagings.archiveText' : 'list.unarchiveText'),
      okText: t(archiving ? 'common.archive' : 'common.unarchive'),
      cancelText: t('common.cancel'),
      okButtonProps: archiving ? { danger: true } : undefined,
      onOk: async () => {
        try {
          await (archiving ? mutations.archive.mutateAsync(row.id) : mutations.unarchive.mutateAsync(row.id))
          void message.success(t(archiving ? 'list.archived' : 'list.unarchived'))
        } catch (error) {
          void message.error(errorMessage(t, error))
        }
      },
    })
  }

  const draft: Packaging = { id: NEW_ROW, name: '', qtyPerPackage: 0, barcode: null, active: true }
  const rows = editingId === NEW_ROW ? [draft, ...packagings] : packagings
  const isEditing = (row: Packaging) => row.id === editingId

  return (
    <Flex vertical gap={12}>
      <Typography.Paragraph type="secondary" style={{ margin: 0 }}>
        {t('packagings.help', { unit: unitCode(baseUnitCode) })}
      </Typography.Paragraph>
      {alertText !== null && <Alert type="error" showIcon title={alertText} />}

      {canEdit && (
        <div>
          <Button disabled={editingId !== null} onClick={() => startEdit(null)}>
            {t('packagings.add')}
          </Button>
        </div>
      )}

      <Form form={form} component={false}>
        <Table<Packaging>
          rowKey="id"
          size="small"
          pagination={false}
          dataSource={rows}
          scroll={{ x: 'max-content' }}
          locale={{ emptyText: t('packagings.empty') }}
          rowClassName={(row) => (row.active ? '' : 'row-archived')}
          columns={[
            {
              key: 'name',
              title: t('packagings.name'),
              render: (_value, row) =>
                isEditing(row) ? (
                  <Form.Item name="name" style={{ margin: 0 }} rules={[required(t), maxLength(t, LIMITS.NAME)]}>
                    <Input autoFocus onPressEnter={() => void save()} />
                  </Form.Item>
                ) : (
                  row.name
                ),
            },
            {
              key: 'qty',
              title: t('packagings.qty', { unit: unitCode(baseUnitCode) }),
              align: 'end',
              render: (_value, row) =>
                isEditing(row) ? (
                  <Form.Item
                    name="qtyPerPackage"
                    style={{ margin: 0 }}
                    rules={[decimalRule(t, { required: true, min: 0, minExclusive: true, maxDecimals: 3 })]}
                  >
                    <DecimalInput onPressEnter={() => void save()} />
                  </Form.Item>
                ) : (
                  formatQuantity(row.qtyPerPackage)
                ),
            },
            {
              key: 'barcode',
              title: t('fields.barcode'),
              render: (_value, row) =>
                isEditing(row) ? (
                  <Form.Item name="barcode" style={{ margin: 0 }} rules={[maxLength(t, LIMITS.BARCODE)]}>
                    <Input onPressEnter={() => void save()} />
                  </Form.Item>
                ) : (
                  row.barcode
                ),
            },
            {
              key: 'active',
              title: t('common.status'),
              render: (_value, row) =>
                row.active ? <Tag color="green">{t('common.active')}</Tag> : <Tag>{t('common.archived')}</Tag>,
            },
            ...(canEdit
              ? [
                  {
                    key: 'actions',
                    render: (_value: unknown, row: Packaging) =>
                      isEditing(row) ? (
                        <Flex gap={4}>
                          <Button size="small" type="primary" loading={saving} onClick={() => void save()}>
                            {t('common.save')}
                          </Button>
                          <Button size="small" disabled={saving} onClick={() => setEditingId(null)}>
                            {t('common.cancel')}
                          </Button>
                        </Flex>
                      ) : (
                        <Flex gap={4}>
                          <Button size="small" type="link" disabled={editingId !== null} onClick={() => startEdit(row)}>
                            {t('packagings.edit')}
                          </Button>
                          <Button
                            size="small"
                            type="link"
                            danger={row.active}
                            disabled={editingId !== null}
                            onClick={() => confirmArchive(row)}
                          >
                            {t(row.active ? 'common.archive' : 'common.unarchive')}
                          </Button>
                        </Flex>
                      ),
                  },
                ]
              : []),
          ]}
        />
      </Form>
    </Flex>
  )
}
