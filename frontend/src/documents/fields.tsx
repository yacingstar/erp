/**
 * Header fields used by every document editor: date input (use it with dateItem from dates.ts),
 * depot (the user's depots only) and supplier (server search).
 */
import { useQuery } from '@tanstack/react-query'
import { DatePicker, Select } from 'antd'
import type { Dayjs } from 'dayjs'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api/client'
import { useSession } from '../auth/session'
import type { Page } from '../crud/listQuery'
import { useDebouncedValue } from '../crud/useDebouncedValue'
import type { PartnerListItem } from '../masterdata/types'
import { codeAndName, systemName } from '../i18n/systemLabels'

export function DateInput(props: { value?: Dayjs | null; onChange?: (value: Dayjs | null) => void; disabled?: boolean; id?: string }) {
  return <DatePicker {...props} style={{ width: '100%' }} format="DD/MM/YYYY" />
}

/** The depots the logged-in user may work in (the server refuses the others with DEPOT_NOT_ACCESSIBLE). */
export function DepotSelect(props: {
  value?: number
  onChange?: (value: number) => void
  disabled?: boolean
  id?: string
  /** shown for a value that is not among the user's depots (an older document) */
  currentLabel?: string
  'aria-label'?: string
  allowClear?: boolean
  placeholder?: string
}) {
  const { me } = useSession()
  const { currentLabel, ...rest } = props
  const options = me.depots.map((depot) => ({ value: depot.id, label: codeAndName('depot', depot) }))
  if (props.value !== undefined && currentLabel !== undefined && !options.some((o) => o.value === props.value)) {
    options.unshift({ value: props.value, label: currentLabel })
  }
  return <Select {...rest} options={options} />
}

/**
 * Customer, searched on the server by code / name (20 at a time, active ones). `currentLabel` as for suppliers.
 * `onPick` also gives the list row (price level, credit limit) of the chosen customer.
 */
export function CustomerSelect(props: {
  value?: number
  onChange?: (value: number | undefined) => void
  disabled?: boolean
  currentLabel?: string
  id?: string
  allowClear?: boolean
  placeholder?: string
  autoFocus?: boolean
  'aria-label'?: string
  onPick?: (customer: PartnerListItem | undefined) => void
}) {
  const { t } = useTranslation()
  const [text, setText] = useState('')
  const q = useDebouncedValue(text)
  const list = useQuery({
    queryKey: ['masterdata', 'customers', 'pick', q],
    queryFn: ({ signal }) =>
      api.get<Page<PartnerListItem>>(
        `/masterdata/customers?${new URLSearchParams({ ...(q.trim() === '' ? {} : { q: q.trim() }), status: 'active', page: '0', size: '20' })}`,
        { signal },
      ),
    staleTime: 30_000,
  })
  const items = list.data?.items ?? []
  const options = items.map((c) => ({ value: c.id, label: codeAndName('customer', c) }))
  if (props.value !== undefined && props.currentLabel !== undefined && !options.some((o) => o.value === props.value)) {
    options.unshift({ value: props.value, label: systemName('customer', props.currentLabel) })
  }
  return (
    <Select
      id={props.id}
      aria-label={props['aria-label']}
      showSearch={{ filterOption: false, onSearch: setText }}
      value={props.value}
      onChange={(value: number | undefined) => {
        props.onChange?.(value)
        props.onPick?.(items.find((c) => c.id === value))
      }}
      disabled={props.disabled}
      allowClear={props.allowClear}
      autoFocus={props.autoFocus}
      placeholder={props.placeholder ?? t('documents.fields.chooseCustomer')}
      loading={list.isFetching}
      options={options}
      notFoundContent={t('list.empty')}
    />
  )
}

/**
 * Supplier, searched on the server by code / name (20 at a time). `currentLabel`: the name to show for the
 * current value (a document opened later: the supplier may not be in the first results).
 */
export function SupplierSelect(props: {
  value?: number
  onChange?: (value: number | undefined) => void
  disabled?: boolean
  currentLabel?: string
  id?: string
  allowClear?: boolean
  placeholder?: string
}) {
  const { t } = useTranslation()
  const [text, setText] = useState('')
  const q = useDebouncedValue(text)
  const list = useQuery({
    queryKey: ['masterdata', 'suppliers', 'pick', q],
    queryFn: ({ signal }) =>
      api.get<Page<PartnerListItem>>(
        `/masterdata/suppliers?${new URLSearchParams({ ...(q.trim() === '' ? {} : { q: q.trim() }), status: 'active', page: '0', size: '20' })}`,
        { signal },
      ),
    staleTime: 30_000,
  })
  const options = (list.data?.items ?? []).map((s) => ({ value: s.id, label: `${s.code} — ${s.name}` }))
  if (props.value !== undefined && props.currentLabel !== undefined && !options.some((o) => o.value === props.value)) {
    options.unshift({ value: props.value, label: props.currentLabel })
  }
  return (
    <Select
      id={props.id}
      showSearch={{ filterOption: false, onSearch: setText }}
      value={props.value}
      onChange={props.onChange}
      disabled={props.disabled}
      allowClear={props.allowClear}
      placeholder={props.placeholder ?? t('documents.fields.chooseSupplier')}
      loading={list.isFetching}
      options={options}
      notFoundContent={t('list.empty')}
    />
  )
}
