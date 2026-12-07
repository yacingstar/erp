import type { TFunction } from 'i18next'
import dayjs from 'dayjs'
import i18n from '.'
import { ApiError } from '../api/client'
import { formatMoney } from '../format/number'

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
 * When the error has a `details.reference` (the backend's request id), " Réf. : K7Q2M9XA4TZB" is added to the
 * message, whatever the code: the user can give it to support, who finds the request in the logs.
 */
export function errorMessage(t: TFunction, error: unknown): string {
  const message = baseMessage(t, error)
  const reference = error instanceof ApiError ? error.details.reference : undefined
  if (typeof reference === 'string' && reference.trim() !== '') {
    return `${message} ${t('errors.reference', { reference })}`
  }
  return message
}

function baseMessage(t: TFunction, error: unknown): string {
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
  // amounts of the payments errors (INSUFFICIENT_CASH, ALLOCATION_EXCEEDS_REMAINING, ACCOUNT_BALANCE_NOT_ZERO)
  const amounts: Record<string, string> = {}
  for (const name of ['balance', 'remaining', 'requested']) {
    const value = error.details[name]
    if (typeof value === 'number' || (typeof value === 'string' && value.trim() !== '' && !Number.isNaN(Number(value)))) {
      amounts[name] = formatMoney(Number(value))
    }
  }
  return {
    ...error.details,
    ...amounts,
    until: typeof lockedUntil === 'string' ? dayjs(lockedUntil).format('L LT') : '',
    date: typeof subscriptionEndsOn === 'string' ? dayjs(subscriptionEndsOn).format('L') : '',
    used: usedByText(usedBy),
  }
}

function usedByText(usedBy: unknown): string {
  if (typeof usedBy !== 'object' || usedBy === null) return ''
  return Object.entries(usedBy)
    .map(([kind, count]) => `${i18n.t(`usedBy.${kind}`, { defaultValue: kind })}${i18n.t('common.colon')}${String(count)}`)
    .join(', ')
}
