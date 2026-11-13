/**
 * Numbers, money and quantities: how they are SHOWN and how typed text is READ.
 *
 * Rules (the same in French and Arabic: Latin digits, as usual in Algeria):
 *  - grouping of thousands with a (non-breaking) space, decimal COMMA:  1 234,56
 *  - amounts (totals, balances)         always 2 decimals                 -> formatAmount   1 234,50
 *  - unit prices / costs                2 to 4 decimals, useless zeros cut -> formatPrice    35,50   35,1234
 *  - quantities                         0 to 3 decimals, useless zeros cut -> formatQuantity 12      12,5
 *  - rates (TVA, timbre)                0 to 2 decimals                   -> formatRate     19   9,5
 *  - money = number + currency        -> formatMoney   "1 234,56 DA" (fr) / "1 234,56 دج" (ar)
 * Written by hand, not with Intl: the result must not depend on the browser's ICU data (some give a narrow
 * no-break space, some a plain one).
 *
 * Reading: parseDecimal accepts "," and ".", spaces inside, and Arabic-Indic digits (٠-٩).
 */
import i18n from '../i18n'

/** Non-breaking space: the group separator, so "1 234,56 DA" is never cut at the end of a line. */
export const GROUP_SEPARATOR = ' '

type Numeric = number | string | null | undefined

function toNumber(value: Numeric): number | null {
  if (value === null || value === undefined || value === '') return null
  const n = typeof value === 'number' ? value : Number(value)
  return Number.isFinite(n) ? n : null
}

/**
 * Like toFixed, but rounds half UP on the decimal digits as written (35.12345 -> "35.1235"); toFixed rounds the
 * binary value, which is 35.12344999... and gives "35.1234".
 */
function toFixedHalfUp(value: number, decimals: number): string {
  const text = String(value)
  if (text.includes('e')) return value.toFixed(decimals) // 1e-7, 1e21: not written in plain digits
  return Number(`${Math.round(Number(`${text}e${decimals}`))}e-${decimals}`).toFixed(decimals)
}

/**
 * `value` with between `minDecimals` and `maxDecimals` decimals (extra zeros beyond the minimum are cut).
 * null / undefined / not a number -> '' (an empty cell).
 */
export function formatDecimal(value: Numeric, minDecimals: number, maxDecimals: number): string {
  const n = toNumber(value)
  if (n === null) return ''
  const [integerPart, fraction = ''] = toFixedHalfUp(Math.abs(n), maxDecimals).split('.')
  let decimals = fraction
  while (decimals.length > minDecimals && decimals.endsWith('0')) decimals = decimals.slice(0, -1)
  const isZero = !/[1-9]/.test(integerPart + decimals)
  const sign = n < 0 && !isZero ? '-' : ''
  const grouped = integerPart.replace(/\B(?=(\d{3})+(?!\d))/g, GROUP_SEPARATOR)
  return sign + grouped + (decimals === '' ? '' : ',' + decimals)
}

/** Amounts, totals: always 2 decimals. 1234.5 -> "1 234,50" */
export const formatAmount = (value: Numeric): string => formatDecimal(value, 2, 2)

/** Unit prices, costs: 2 to 4 decimals. 35.5 -> "35,50", 35.1234 -> "35,1234" */
export const formatPrice = (value: Numeric): string => formatDecimal(value, 2, 4)

/** Quantities: up to 3 decimals. 12 -> "12", 12.5 -> "12,5" */
export const formatQuantity = (value: Numeric): string => formatDecimal(value, 0, 3)

/** Rates in percent: 19 -> "19", 9.5 -> "9,5" (add the % yourself) */
export const formatRate = (value: Numeric): string => formatDecimal(value, 0, 2)

/** The short currency name in the current language: DZD -> "DA" (fr) / "دج" (ar). Other codes are shown as they are. */
export function currencySymbol(currency: string): string {
  return i18n.t(`money.${currency}`, { defaultValue: currency })
}

/** "1 234,56 DA". `kind`: 'amount' (2 decimals, default) or 'price' (2 to 4 decimals). Empty for no value. */
export function formatMoney(value: Numeric, currency = 'DZD', kind: 'amount' | 'price' = 'amount'): string {
  const number = kind === 'price' ? formatPrice(value) : formatAmount(value)
  return number === '' ? '' : `${number}${GROUP_SEPARATOR}${currencySymbol(currency)}`
}

// ---------- reading what the user typed ----------

const ARABIC_INDIC_ZERO = 0x0660 // ٠ ... ٩
const EXTENDED_ARABIC_INDIC_ZERO = 0x06f0 // ۰ ... ۹ (Persian / Urdu keyboards)

/** Typed text -> a plain "-1234.5" string, or null when the text is empty. Not validated. */
function normalizeDecimalText(text: string): string | null {
  const cleaned = text
    .replace(/[٠-٩]/g, (digit) => String(digit.charCodeAt(0) - ARABIC_INDIC_ZERO))
    .replace(/[۰-۹]/g, (digit) => String(digit.charCodeAt(0) - EXTENDED_ARABIC_INDIC_ZERO))
    .replace(/[٫٬]/g, (mark) => (mark === '٫' ? '.' : '')) // Arabic decimal / thousands marks
    .replace(/[\s  ]/g, '') // spaces used as thousands separator
    .replace(',', '.')
  return cleaned === '' ? null : cleaned
}

/**
 * Reads a number typed by the user: "12,5", "12.5", "1 234,56", "٣٫٥".
 * Returns null for an empty text and NaN for something that is not a number ("abc", "1,2,3", "1.2.3").
 */
export function parseDecimal(text: string): number | null {
  const normalized = normalizeDecimalText(text)
  if (normalized === null) return null
  return /^-?(\d+\.?\d*|\.\d+)$/.test(normalized) ? Number(normalized) : Number.NaN
}

/** How many digits follow the decimal separator in the typed text ("12,345" -> 3, "12" -> 0). */
export function decimalPlaces(text: string): number {
  const normalized = normalizeDecimalText(text)
  const dot = normalized?.indexOf('.') ?? -1
  return normalized === null || dot < 0 ? 0 : normalized.length - dot - 1
}

/** A number as editable text: decimal comma, no grouping. 1234.5 -> "1234,5". null -> "". */
export function toInputText(value: Numeric): string {
  const n = toNumber(value)
  return n === null ? '' : String(n).replace('.', ',')
}

/** `value` rounded to `decimals` decimals (half up, like the backend's HALF_UP): 35.5 x 12 -> 426. */
export function roundTo(value: number, decimals: number): number {
  const factor = 10 ** decimals
  return Math.round((value + Number.EPSILON) * factor) / factor
}
