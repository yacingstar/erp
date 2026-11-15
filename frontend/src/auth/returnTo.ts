/**
 * "Go back where you were going": when a visitor without session opens an /app URL, the login page remembers it
 * (router state `{ from }`) and goes there after login instead of the dashboard.
 *
 * Only paths inside /app are accepted: a `from` that could send the user to another site ("//evil.com",
 * "https://...") or to a page outside the app is ignored.
 */
/** The page of the first login with a temporary password (see RequireSession). */
export const CHOOSE_PASSWORD_PATH = '/choose-password'

export interface ReturnState {
  from: string
}

/** The remembered path, if it is a safe /app URL (path + query + hash), else null. */
export function safeReturnPath(state: unknown): string | null {
  const from = (state as Partial<ReturnState> | null | undefined)?.from
  if (typeof from !== 'string') return null
  if (from !== '/app' && !from.startsWith('/app/') && !from.startsWith('/app?') && !from.startsWith('/app#')) {
    return null
  }
  return from
}

/** Router state to give to <Navigate to="/login"> / navigate('/login'): remembers the current URL if it is in /app. */
export function returnState(location: { pathname: string; search: string; hash: string }): ReturnState | undefined {
  const from = location.pathname + location.search + location.hash
  return safeReturnPath({ from }) === null ? undefined : { from }
}
