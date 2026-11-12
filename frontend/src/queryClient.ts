import { QueryClient } from '@tanstack/react-query'
import { ApiError } from './api/client'

/**
 * The TanStack Query cache of the whole app. Queries that failed with a 4xx (not logged in, forbidden, not
 * found, invalid...) are not retried: asking again would give the same answer. Network / server errors are
 * retried once.
 */
export const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      retry: (failureCount, error) =>
        !(error instanceof ApiError && error.status >= 400 && error.status < 500) && failureCount < 1,
    },
  },
})
