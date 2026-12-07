import { useQueryClient } from '@tanstack/react-query'
import { Alert, App, Button, Empty, Flex, Skeleton, Table, Tag, Typography } from 'antd'
import { useEffect, useMemo, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { DecimalInput } from '../components/DecimalInput'
import { formatPrice, formatQuantity } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'
import { askReload, isStaleVersion } from '../api/staleVersion'
import { products, usePriceGrid, useSavePrices } from './api'
import { cellKey, cellsToSave, effectivePrice, priceProblem, valuesFromGrid, type CellValues } from './priceGrid'
import type { PriceGrid, PriceLevelColumn, PriceRow } from './types'
import { systemName, unitCode } from '../i18n/systemLabels'

interface PricesTabProps {
  productId: number
  baseUnitCode: string
  /** the user has masterdata.prices.edit: without it the grid is read-only and has no Save button */
  canEdit: boolean
  /** tells the drawer there are unsaved prices (it asks before closing) */
  onDirtyChange: (dirty: boolean) => void
}

/** Prix: loads the grid of the product, then shows the editor. */
export function PricesTab(props: PricesTabProps) {
  const { t } = useTranslation()
  const grid = usePriceGrid(props.productId)
  if (grid.isPending) return <Skeleton active />
  if (grid.error) return <Alert type="error" showIcon title={errorMessage(t, grid.error)} />
  return <PriceGridEditor {...props} grid={grid.data} />
}

/**
 * The price grid of a product: one row per price level, one column for the base unit and one per packaging.
 * A packaging cell left empty is not "free": it uses base price x quantity per packaging, shown as the hint
 * ("= 426,00"). One Save sends the whole grid (cells with a price are stored, empty ones are removed).
 * Editable only with masterdata.prices.edit.
 */
export function PriceGridEditor({ grid, baseUnitCode, canEdit, onDirtyChange }: PricesTabProps & { grid: PriceGrid }) {
  const { t } = useTranslation()
  const { message, modal } = App.useApp()
  const queryClient = useQueryClient()
  const save = useSavePrices(grid.productId)
  const saved = useMemo(() => valuesFromGrid(grid), [grid])
  const [values, setValues] = useState<CellValues>(saved)
  const [alertText, setAlertText] = useState<string | null>(null)

  const dirty = Object.keys({ ...saved, ...values }).some((key) => (values[key] ?? null) !== (saved[key] ?? null))
  const hasProblem = Object.values(values).some((value) => priceProblem(value) !== null)

  useEffect(() => {
    onDirtyChange(dirty)
  }, [dirty, onDirtyChange])
  useEffect(() => () => onDirtyChange(false), [onDirtyChange])

  const baseRow = grid.rows.find((row) => row.packagingId === null)
  const packagingRows = grid.rows.filter((row) => row.packagingId !== null)

  function cell(level: PriceLevelColumn, row: PriceRow) {
    const key = cellKey(level.id, row.packagingId)
    const value = values[key] ?? null
    const problem = priceProblem(value)
    const hint =
      row.packagingId === null ? null : effectivePrice(values[cellKey(level.id, null)], row.qtyPerPackage)
    const placeholder = hint === null ? undefined : `= ${formatPrice(hint)}`
    return (
      <div>
        <DecimalInput
          value={value}
          disabled={!canEdit}
          status={problem === null ? undefined : 'error'}
          placeholder={placeholder}
          aria-label={`${systemName('priceLevel', level.name)} — ${row.name}`}
          style={{ minWidth: 130 }}
          onChange={(next) => setValues((current) => ({ ...current, [key]: next }))}
        />
        {problem !== null && <Typography.Text type="danger">{t(`prices.problem.${problem}`)}</Typography.Text>}
      </div>
    )
  }

  if (grid.levels.length === 0) return <Empty description={t('prices.noLevels')} />

  return (
    <Flex vertical gap={12}>
      <Typography.Paragraph type="secondary" style={{ margin: 0 }}>
        {t('prices.help', { unit: unitCode(baseUnitCode) })}
      </Typography.Paragraph>
      {!canEdit && <Alert type="info" showIcon title={t('prices.readOnly')} />}
      {alertText !== null && <Alert type="error" showIcon title={alertText} />}

      <Table<PriceLevelColumn>
        rowKey="id"
        size="small"
        pagination={false}
        dataSource={grid.levels}
        scroll={{ x: 'max-content' }}
        columns={[
          {
            key: 'level',
            title: t('prices.level'),
            render: (_value, level) => (
              <Flex gap={8} align="center">
                {systemName('priceLevel', level.name)}
                {level.isDefault && <Tag color="blue">{t('priceLevels.default')}</Tag>}
              </Flex>
            ),
          },
          ...(baseRow === undefined
            ? []
            : [{ key: 'base', title: t('prices.baseUnit', { unit: unitCode(baseUnitCode) }), render: (_value: unknown, level: PriceLevelColumn) => cell(level, baseRow) }]),
          ...packagingRows.map((row) => ({
            key: `pack-${row.packagingId}`,
            title: `${row.name} (× ${formatQuantity(row.qtyPerPackage)})`,
            render: (_value: unknown, level: PriceLevelColumn) => cell(level, row),
          })),
        ]}
      />

      {canEdit && (
        <Flex justify="end" gap={8}>
          <Button disabled={!dirty || save.isPending} onClick={() => setValues(saved)}>
            {t('prices.reset')}
          </Button>
          <Button
            type="primary"
            disabled={!dirty || hasProblem}
            loading={save.isPending}
            onClick={() =>
              save.mutate({ prices: cellsToSave(grid, values), version: grid.version }, {
                onSuccess: () => {
                  setAlertText(null)
                  void message.success(t('prices.saved'))
                },
                onError: (error) => {
                  if (isStaleVersion(error)) {
                    askReload(modal, t, () => {
                      void queryClient.invalidateQueries({ queryKey: products.key })
                    })
                  } else setAlertText(errorMessage(t, error))
                },
              })
            }
          >
            {t('prices.save')}
          </Button>
        </Flex>
      )}
    </Flex>
  )
}
