import dayjs from 'dayjs'

/** '2026-03-01' (API date) -> '01/03/2026'; empty for no date. Same order in French and Arabic. */
export function formatDate(value: string | null | undefined): string {
  return value ? dayjs(value).format('DD/MM/YYYY') : ''
}

/** An API instant ('2026-03-01T10:15:00Z') in local time: '01/03/2026 11:15'. */
export function formatDateTime(value: string | null | undefined): string {
  return value ? dayjs(value).format('DD/MM/YYYY HH:mm') : ''
}
