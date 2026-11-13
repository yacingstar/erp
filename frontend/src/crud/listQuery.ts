/**
 * The query string of a list request, built from what the list screen shows: search text, status filter, page,
 * sort, and extra filters of the screen (family, wilaya...). Same rules as the backend (report 13):
 *   ?q=text&status=active|archived|all&familyId=3&page=0&size=50&sort=name,desc
 * `page` is 0-based; `sort` is `field` or `field,desc`; small lists that are not paged send no page / size / sort.
 */

export type StatusFilter = 'active' | 'archived' | 'all'

export const STATUS_FILTERS: readonly StatusFilter[] = ['active', 'archived', 'all']

export interface SortState {
  field: string
  order: 'asc' | 'desc'
}

/** An extra filter value: undefined / null / '' = no filter (not sent). */
export type FilterValue = string | number | null | undefined

export interface ListState {
  search: string
  status: StatusFilter
  /** 0-based */
  page: number
  size: number
  sort: SortState | null
  filters: Record<string, FilterValue>
}

export const DEFAULT_PAGE_SIZE = 50

export const PAGE_SIZE_OPTIONS = [20, 50, 100, 200] as const

/** `sort` parameter value: "name" or "name,desc". */
export function sortParam(sort: SortState): string {
  return sort.order === 'desc' ? `${sort.field},desc` : sort.field
}

/**
 * The query string (without "?"). Parameters come in a fixed order: q, status, extra filters (in the order given),
 * page, size, sort. An empty search is not sent.
 */
export function buildListQuery(state: ListState, options: { paged?: boolean } = {}): string {
  const paged = options.paged ?? true
  const params = new URLSearchParams()
  const search = state.search.trim()
  if (search !== '') params.set('q', search)
  params.set('status', state.status)
  for (const [name, value] of Object.entries(state.filters)) {
    if (value !== undefined && value !== null && value !== '') params.set(name, String(value))
  }
  if (paged) {
    params.set('page', String(state.page))
    params.set('size', String(state.size))
    if (state.sort !== null) params.set('sort', sortParam(state.sort))
  }
  return params.toString()
}

/** One page of a paged list (answer of the backend). */
export interface Page<T> {
  items: T[]
  /** 0-based */
  page: number
  size: number
  totalItems: number
  totalPages: number
}
