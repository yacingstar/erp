import { useQuery } from '@tanstack/react-query'
import { App, Button, Card, Col, Form, Input, Row, Select, Table, Typography } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api/client'
import { DecimalInput } from '../components/DecimalInput'
import { decimalRule, LIMITS, maxLength, required } from '../crud/rules'
import { SupplierSelect } from '../documents/fields'
import { formatMoney } from '../format/number'
import type { SupplierDetail } from '../masterdata/types'
import { purchasesApi } from './api'
import type { AllocationMethod, LandedCost, LandedCostRequest, PurchaseDetail } from './types'

interface CostForm {
  description: string
  amountHt: number | null
  supplierId?: number
  allocationMethod: AllocationMethod
}

export interface LandedCostsPanelProps {
  documentId: number | null
  costs: readonly LandedCost[]
  /** draft + purchases.create */
  editable: boolean
  /** unsaved changes on the document: save first (adding a cost reloads the document from the server) */
  dirty: boolean
  currency: string
  /** the server's new version of the document (totals and line shares recomputed) */
  onDetail: (detail: PurchaseDetail) => void
  onError: (error: unknown) => void
}

/**
 * Frais d'approche of a reception (or a direct invoice): description, montant HT, transporteur (a supplier,
 * optional), répartition par valeur (default) ou par quantité. Every change is sent at once; the server spreads
 * the costs over the lines and answers the whole document.
 */
export function LandedCostsPanel(props: LandedCostsPanelProps) {
  const { t } = useTranslation()
  const { modal } = App.useApp()
  const [form] = Form.useForm<CostForm>()
  const [editing, setEditing] = useState<number | null>(null)
  const [busy, setBusy] = useState(false)
  const canChange = props.editable && props.documentId !== null && !props.dirty

  async function send(work: () => Promise<PurchaseDetail>) {
    setBusy(true)
    try {
      props.onDetail(await work())
      form.resetFields()
      setEditing(null)
    } catch (error) {
      props.onError(error)
    } finally {
      setBusy(false)
    }
  }

  function submit(values: CostForm) {
    const id = props.documentId as number
    const body: LandedCostRequest = {
      description: values.description,
      amountHt: values.amountHt as number,
      supplierId: values.supplierId ?? null,
      allocationMethod: values.allocationMethod,
    }
    void send(() => (editing === null ? purchasesApi.addLandedCost(id, body) : purchasesApi.updateLandedCost(id, editing, body)))
  }

  function askDelete(cost: LandedCost) {
    modal.confirm({
      title: t('purchases.landed.deleteTitle', { name: cost.description }),
      okText: t('documents.actions.delete'),
      cancelText: t('common.cancel'),
      okButtonProps: { danger: true },
      onOk: () => send(() => purchasesApi.deleteLandedCost(props.documentId as number, cost.id)),
    })
  }

  return (
    <Card size="small" title={t('purchases.landed.title')}>
      <Typography.Paragraph type="secondary">{t('purchases.landed.help')}</Typography.Paragraph>
      <Table<LandedCost>
        rowKey="id"
        size="small"
        pagination={false}
        dataSource={[...props.costs]}
        locale={{ emptyText: t('purchases.landed.empty') }}
        columns={[
          { key: 'description', title: t('purchases.landed.description'), dataIndex: 'description' },
          { key: 'amount', title: t('purchases.landed.amountHt'), dataIndex: 'amountHt', align: 'end', render: (v: number) => formatMoney(v, props.currency) },
          { key: 'carrier', title: t('purchases.landed.carrier'), dataIndex: 'supplierId', render: (id: number | null) => <SupplierName id={id} /> },
          { key: 'method', title: t('purchases.landed.method'), dataIndex: 'allocationMethod', render: (m: AllocationMethod) => t(`purchases.landed.methods.${m}`) },
          ...(canChange
            ? [
                {
                  key: 'actions',
                  render: (_v: unknown, cost: LandedCost) => (
                    <>
                      <Button
                        type="link"
                        size="small"
                        onClick={() => {
                          setEditing(cost.id)
                          form.setFieldsValue({ ...cost, supplierId: cost.supplierId ?? undefined })
                        }}
                      >
                        {t('purchases.landed.edit')}
                      </Button>
                      <Button type="link" size="small" danger onClick={() => askDelete(cost)}>
                        {t('documents.actions.delete')}
                      </Button>
                    </>
                  ),
                },
              ]
            : []),
        ]}
      />
      {props.editable && props.documentId === null && (
        <Typography.Paragraph type="secondary" style={{ marginTop: 8 }}>
          {t('purchases.landed.saveFirst')}
        </Typography.Paragraph>
      )}
      {props.editable && props.documentId !== null && props.dirty && (
        <Typography.Paragraph type="warning" style={{ marginTop: 8 }}>
          {t('purchases.landed.saveChangesFirst')}
        </Typography.Paragraph>
      )}
      {canChange && (
        <Form<CostForm>
          form={form}
          layout="vertical"
          style={{ marginTop: 12 }}
          initialValues={{ allocationMethod: 'VALUE' }}
          onFinish={submit}
        >
          <Row gutter={8}>
            <Col xs={24} md={7}>
              <Form.Item name="description" label={t('purchases.landed.description')} rules={[required(t), maxLength(t, LIMITS.NAME)]}>
                <Input />
              </Form.Item>
            </Col>
            <Col xs={12} md={4}>
              <Form.Item
                name="amountHt"
                label={t('purchases.landed.amountHt')}
                rules={[decimalRule(t, { required: true, min: 0, minExclusive: true, maxDecimals: 2 })]}
              >
                <DecimalInput />
              </Form.Item>
            </Col>
            <Col xs={12} md={6}>
              <Form.Item name="supplierId" label={t('purchases.landed.carrier')}>
                <SupplierSelect allowClear placeholder={t('purchases.landed.noCarrier')} />
              </Form.Item>
            </Col>
            <Col xs={12} md={4}>
              <Form.Item name="allocationMethod" label={t('purchases.landed.method')}>
                <Select
                  options={(['VALUE', 'QUANTITY'] as const).map((m) => ({ value: m, label: t(`purchases.landed.methods.${m}`) }))}
                />
              </Form.Item>
            </Col>
            <Col xs={12} md={3} style={{ display: 'flex', alignItems: 'center', gap: 4, paddingTop: 6 }}>
              <Button htmlType="submit" type="primary" loading={busy}>
                {editing === null ? t('purchases.landed.add') : t('common.save')}
              </Button>
              {editing !== null && (
                <Button
                  onClick={() => {
                    setEditing(null)
                    form.resetFields()
                  }}
                >
                  {t('common.cancel')}
                </Button>
              )}
            </Col>
          </Row>
        </Form>
      )}
    </Card>
  )
}

/** The name of a supplier by id (the transporter of a cost), from its detail. */
function SupplierName({ id }: { id: number | null }) {
  const supplier = useQuery({
    queryKey: ['masterdata', 'suppliers', 'name', id],
    queryFn: ({ signal }) => api.get<SupplierDetail>(`/masterdata/suppliers/${id}`, { signal }),
    enabled: id !== null,
    staleTime: 60_000,
  })
  if (id === null) return null
  return <>{supplier.data ? `${supplier.data.code} — ${supplier.data.name}` : '…'}</>
}
