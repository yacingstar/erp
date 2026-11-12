import type { TFunction } from 'i18next'
import dayjs from 'dayjs'
import i18n from '.'
import { ApiError } from '../api/client'

/**
 * The message to show for an error, in the current language.
 * The backend sends a stable `code` (e.g. ACCOUNT_LOCKED); its text is `errors.<code>` in fr.json / ar.json.
 * Unknown codes and non-API errors get the generic `errors.UNKNOWN`.
 */
export function errorMessage(t: TFunction, error: unknown): string {
  if (error instanceof ApiError) {
    const key = `errors.${error.code}`
    if (i18n.exists(key)) {
      return t(key, valuesFor(error))
    }
  }
  return t('errors.UNKNOWN')
}

/** Values inserted in the message ({{until}}, {{date}}, {{minLength}}...), dates in local time. */
function valuesFor(error: ApiError): Record<string, unknown> {
  const { lockedUntil, subscriptionEndsOn } = error.details
  return {
    ...error.details,
    until: typeof lockedUntil === 'string' ? dayjs(lockedUntil).format('L LT') : '',
    date: typeof subscriptionEndsOn === 'string' ? dayjs(subscriptionEndsOn).format('L') : '',
  }
}
