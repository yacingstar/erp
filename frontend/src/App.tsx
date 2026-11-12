import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider } from 'react-router'
import { LocaleProvider } from './i18n/LocaleProvider'
import { queryClient } from './queryClient'
import { router } from './router'

/** Providers of the whole app: data cache (TanStack Query), language + antd locale/direction, routes. */
export default function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <LocaleProvider>
        <RouterProvider router={router} />
      </LocaleProvider>
    </QueryClientProvider>
  )
}
