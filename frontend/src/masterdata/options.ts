/**
 * Drop-down options built from the reference data (units, TVA, price levels, families).
 * Archived rows are listed too but disabled and marked "(archivé)": a record that still points to an archived
 * unit keeps showing its name, and nobody can pick an archived one for a new record.
 * The lists come from the cache (30 s), so many forms on one screen do not mean many requests.
 */
import type { TFunction } from 'i18next'
import { useMemo } from 'react'
import { useTranslation } from 'react-i18next'
import { formatRate } from '../format/number'
import { isLanguage, type Language } from '../i18n'
import { priceLevels, taxRates, units, useFamilyTree } from './api'
import type { FamilyNode, Unit } from './types'
import { systemName, unitCode } from '../i18n/systemLabels'

export interface SelectOption {
  value: number
  label: string
  disabled: boolean
}

export interface TreeOption {
  value: number
  title: string
  disabled: boolean
  children: TreeOption[]
}

function withArchivedMark(t: TFunction, label: string, active: boolean): string {
  return active ? label : `${label} (${t('common.archivedShort')})`
}

/** The name of a unit in the user's language (French if there is no Arabic name). */
export function unitName(unit: Pick<Unit, 'nameFr' | 'nameAr'>, language: Language): string {
  if (language === 'ar' && unit.nameAr) return unit.nameAr
  return systemName('unit', unit.nameFr)
}

function useLanguage(): Language {
  const { i18n } = useTranslation()
  return isLanguage(i18n.language) ? i18n.language : 'fr'
}

export function useUnitOptions() {
  const { t } = useTranslation()
  const language = useLanguage()
  const query = units.useAllRows()
  const options = useMemo<SelectOption[]>(
    () =>
      query.data?.map((unit) => ({
        value: unit.id,
        label: withArchivedMark(t, `${unitCode(unit.code)} — ${unitName(unit, language)}`, unit.active),
        disabled: !unit.active,
      })) ?? [],
    [query.data, t, language],
  )
  return { options, isPending: query.isPending }
}

export function useTaxRateOptions() {
  const { t } = useTranslation()
  const query = taxRates.useAllRows()
  const options = useMemo<SelectOption[]>(
    () =>
      query.data?.map((rate) => ({
        value: rate.id,
        label: withArchivedMark(t, `${rate.code} — ${formatRate(rate.rate)} %`, rate.active),
        disabled: !rate.active,
      })) ?? [],
    [query.data, t],
  )
  return { options, isPending: query.isPending }
}

export function usePriceLevelOptions() {
  const { t } = useTranslation()
  const query = priceLevels.useAllRows()
  const options = useMemo<SelectOption[]>(
    () =>
      query.data?.map((level) => ({
        value: level.id,
        label: withArchivedMark(t, systemName('priceLevel', level.name), level.active),
        disabled: !level.active,
      })) ?? [],
    [query.data, t],
  )
  /** the default level (for "Niveau par défaut : Gros") */
  const defaultLevel = query.data?.find((level) => level.isDefault && level.active)
  return { options, defaultLevel, isPending: query.isPending, levels: query.data }
}

/** A family tree as TreeSelect data. `excludeId`: that family and everything below it are left out (a family can't be its own parent). */
export function toTreeOptions(t: TFunction, nodes: FamilyNode[], excludeId?: number): TreeOption[] {
  return nodes
    .filter((node) => node.id !== excludeId)
    .map((node) => ({
      value: node.id,
      title: withArchivedMark(t, node.name, node.active),
      disabled: !node.active,
      children: toTreeOptions(t, node.children, excludeId),
    }))
}

/** The families as a tree for a TreeSelect; `excludeId` as in toTreeOptions. */
export function useFamilyTreeOptions(excludeId?: number) {
  const { t } = useTranslation()
  const query = useFamilyTree('all')
  const options = useMemo(() => toTreeOptions(t, query.data ?? [], excludeId), [query.data, t, excludeId])
  return { options, isPending: query.isPending }
}
