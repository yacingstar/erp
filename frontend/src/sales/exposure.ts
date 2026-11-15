import { useQuery } from '@tanstack/react-query'
import { SALES_KEY, salesApi } from './api'

export const EXPOSURE_KEY = [...SALES_KEY, 'exposure'] as const

/** The customer's credit position (GET /sales/customers/{id}/exposure), refreshed after every save / validation. */
export function useExposure(customerId: number | undefined | null) {
  return useQuery({
    queryKey: [...EXPOSURE_KEY, customerId],
    queryFn: ({ signal }) => salesApi.exposure(customerId as number, signal),
    enabled: customerId !== undefined && customerId !== null,
    staleTime: 10_000,
  })
}
