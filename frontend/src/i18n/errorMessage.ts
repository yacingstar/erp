import type { TFunction } from 'i18next'
import dayjs from 'dayjs'
import i18n from '.'
import { ApiError } from '../api/client'

/**
 * True when the server cannot be reached: no network at all (NETWORK_ERROR) or a proxy / gateway that answers
 * 502, 503 or 504 with its own page (HTTP_ERROR: not our JSON). Screens show "Serveur indisponible, réessayez
 * dans un instant" for these.
 */
export function isServerUnavailable(error: unknown): boolean {
  if (!(error instanceof ApiError)) return false
  return (
    error.code === 'NETWORK_ERROR' ||
    (error.code === 'HTTP_ERROR' && (error.status === 502 || error.status === 503 || error.status === 504))
  )
}

/**
 * The message to show for an error, in the current language.
 * The backend sends a stable `code` (e.g. ACCOUNT_LOCKED); its text is `errors.<code>` in fr.json / ar.json.
 * Server unreachable -> `errors.SERVER_UNAVAILABLE`. Unknown codes and non-API errors get the generic
 * `errors.UNKNOWN`.
 */
export function errorMessage(t: TFunction, error: unknown): string {
  if (isServerUnavailable(error)) {
    return t('errors.SERVER_UNAVAILABLE')
  }
  if (error instanceof ApiError) {
    const key = `errors.${error.code}`
    if (i18n.exists(key)) {
      return t(key, valuesFor(error))
    }
  }
  return t('errors.UNKNOWN')
}

/**
 * Values inserted in the message ({{until}}, {{date}}, {{minLength}}, {{used}}...), dates in local time.
 * `used` = "produits : 3, clients : 2" built from the `usedBy` counts of an IN_USE error.
 */
function valuesFor(error: ApiError): Record<string, unknown> {
  const { lockedUntil, subscriptionEndsOn, usedBy } = error.details
  return {
    ...error.details,
    until: typeof lockedUntil === 'string' ? dayjs(lockedUntil).format('L LT') : '',
    date: typeof subscriptionEndsOn === 'string' ? dayjs(subscriptionEndsOn).format('L') : '',
    used: usedByText(usedBy),
  }
}

function usedByText(usedBy: unknown): string {
  if (typeof usedBy !== 'object' || usedBy === null) return ''
  return Object.entries(usedBy)
    .map(([kind, count]) => `${i18n.t(`usedBy.${kind}`, { defaultValue: kind })} : ${String(count)}`)
    .join(', ')
}
