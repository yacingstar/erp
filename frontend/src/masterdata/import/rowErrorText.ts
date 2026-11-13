import type { TFunction } from 'i18next'
import type { ImportRowError } from '../types'

/** The text of one row error, from its code and parameters ("Valeur trop longue (max 50)"). */
export function rowErrorText(t: TFunction, error: ImportRowError): string {
  const params: Record<string, unknown> = {}
  for (const [name, value] of Object.entries(error.params ?? {})) {
    params[name] = Array.isArray(value) ? value.join(' / ') : value
  }
  return t(`import.rowErrors.${error.code}`, { ...params, defaultValue: t('import.rowErrors.UNKNOWN', { code: error.code }) })
}
