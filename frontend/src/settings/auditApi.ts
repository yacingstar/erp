/**
 * Paramètres > Journal d'audit (prompt 24): GET /api/settings/audit (paged, newest first) and /options, both
 * platform.audit.view. Read-only: the audit log is insert-only in the database.
 */
import { api } from '../api/client'

export type AuditValues = Record<string, unknown>

export interface AuditEntry {
  id: number
  at: string
  /** null = the platform (CLI) */
  userId: number | null
  userName: string | null
  /** null = a change of the whole tenant (users, roles, subscription), not of one company */
  companyId: number | null
  companyName: string | null
  entityType: string
  entityId: number
  action: string
  oldValues: AuditValues | null
  newValues: AuditValues | null
}

export interface AuditPage {
  items: AuditEntry[]
  page: number
  size: number
  totalItems: number
  totalPages: number
}

export interface AuditOptions {
  entityTypes: string[]
  actions: string[]
  users: { id: number; name: string }[]
}

export interface AuditFilters {
  userId?: number
  entityType?: string
  entityId?: number
  action?: string
  /** yyyy-MM-dd; both missing = the current month (server default) */
  from?: string
  to?: string
}

/** The query string of the list, in a fixed order, empty filters left out. */
export function auditQuery(filters: AuditFilters, page: number, size: number): string {
  const params = new URLSearchParams()
  for (const key of ['userId', 'entityType', 'entityId', 'action', 'from', 'to'] as const) {
    const value = filters[key]
    if (value !== undefined && value !== '') params.set(key, String(value))
  }
  params.set('page', String(page))
  params.set('size', String(size))
  return params.toString()
}

export const auditApi = {
  list: (query: string, signal?: AbortSignal) => api.get<AuditPage>(`/settings/audit?${query}`, { signal }),
  options: (signal?: AbortSignal) => api.get<AuditOptions>('/settings/audit/options', { signal }),
}

/** One line of the detail: a field and its value before → after (only the fields that are in the row). */
export interface AuditChange {
  field: string
  before: unknown
  after: unknown
}

/**
 * The fields of a row, old → new. Nested objects (the price grid's "prices") are flattened as "prices › Gros / PCS"
 * so every changed cell is one line.
 */
export function auditChanges(entry: Pick<AuditEntry, 'oldValues' | 'newValues'>): AuditChange[] {
  const flat = (values: AuditValues | null, prefix = ''): Record<string, unknown> => {
    const out: Record<string, unknown> = {}
    for (const [key, value] of Object.entries(values ?? {})) {
      const name = prefix === '' ? key : `${prefix} › ${key}`
      if (value !== null && typeof value === 'object' && !Array.isArray(value)) {
        Object.assign(out, flat(value as AuditValues, name))
      } else {
        out[name] = value
      }
    }
    return out
  }
  const before = flat(entry.oldValues)
  const after = flat(entry.newValues)
  const fields = [...new Set([...Object.keys(before), ...Object.keys(after)])]
  return fields.map((field) => ({ field, before: before[field], after: after[field] }))
}

/** A value as shown in the detail: empty for null / missing, JSON for anything that is not text or a number. */
export function auditValueText(value: unknown): string {
  if (value === null || value === undefined) return ''
  if (typeof value === 'string' || typeof value === 'number' || typeof value === 'boolean') return String(value)
  return JSON.stringify(value)
}
