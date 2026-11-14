import type { FilterValue, SortState } from '../crud/listQuery'
import type { DocumentStatus } from './types'

export type StatusChoice = 'all' | DocumentStatus

export interface DocumentListState {
  search: string
  status: StatusChoice
  from: string | null
  to: string | null
  /** 0-based */
  page: number
  size: number
  sort: SortState | null
  filters: Record<string, FilterValue>
}

/**
 * Query string of a document list (purchases, transfers, counts, later sales): q, status (left out for "all"),
 * from / to (yyyy-MM-dd), the screen's own filters (docType, supplierId, depotId...), page (0-based), size, sort.
 */
export function buildDocumentQuery(state: DocumentListState): string {
  const params = new URLSearchParams()
  const q = state.search.trim()
  if (q !== '') params.set('q', q)
  if (state.status !== 'all') params.set('status', state.status)
  if (state.from !== null) params.set('from', state.from)
  if (state.to !== null) params.set('to', state.to)
  for (const [name, value] of Object.entries(state.filters)) {
    if (value !== undefined && value !== null && value !== '') params.set(name, String(value))
  }
  params.set('page', String(state.page))
  params.set('size', String(state.size))
  if (state.sort !== null) params.set('sort', state.sort.order === 'desc' ? `${state.sort.field},desc` : state.sort.field)
  return params.toString()
}
