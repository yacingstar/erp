import type { Me } from '../api/auth'

/**
 * True if the logged-in user has this permission code (e.g. "sales.create") in the current company.
 * Only hides or shows things in the UI: the backend checks every permission again.
 */
export function hasPermission(me: Pick<Me, 'permissions'> | null, code: string): boolean {
  return me?.permissions.includes(code) ?? false
}

/** True if at least one permission starts with one of the prefixes (e.g. "sales."). */
export function hasAnyPermissionIn(permissions: readonly string[], prefixes: readonly string[]): boolean {
  return permissions.some((code) => prefixes.some((prefix) => code.startsWith(prefix)))
}
