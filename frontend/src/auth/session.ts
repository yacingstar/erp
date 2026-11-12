import { useQuery, type QueryClient } from '@tanstack/react-query'
import { getMe, type Me } from '../api/auth'
import { hasPermission } from './permissions'

/** TanStack Query cache key of "who am I" (GET /api/auth/me). */
export const ME_KEY = ['me'] as const

/**
 * The logged-in user, from the cache (fetched once, refreshed in the background when the window gets the focus
 * again and the data is older than one minute). `me` is null when nobody is logged in.
 */
export function useAuth() {
  const query = useQuery({
    queryKey: ME_KEY,
    queryFn: ({ signal }) => getMe(signal),
    staleTime: 60_000,
  })
  const me = query.data ?? null
  return {
    me,
    isPending: query.isPending,
    error: query.error,
    refetch: query.refetch,
    hasPermission: (code: string) => hasPermission(me, code),
  }
}

/**
 * For pages inside <RequireSession>: the user is known, so `me` is never null here.
 * (Throws if used outside the guard: a programming mistake.)
 */
export function useSession(): { me: Me; hasPermission: (code: string) => boolean } {
  const { me } = useAuth()
  if (me === null) {
    throw new Error('useSession() used outside <RequireSession>')
  }
  return { me, hasPermission: (code: string) => hasPermission(me, code) }
}

/**
 * The session changed (login, logout, other company, session ended): keep the new `me` and throw away every
 * other cached answer, which belonged to the previous user or company.
 */
export function resetSessionData(queryClient: QueryClient, me: Me | null): void {
  queryClient.removeQueries({ predicate: (query) => query.queryKey[0] !== ME_KEY[0] })
  queryClient.setQueryData(ME_KEY, me)
}
