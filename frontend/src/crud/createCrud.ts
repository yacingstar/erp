/**
 * The REST calls + TanStack Query hooks of one kind of master data (products, units, depots...), written once.
 * Every entity of the backend follows the same pattern (report 13):
 *
 *   GET  {base}?q&status&...      list (array) or page ({items, page, size, totalItems, totalPages})
 *   GET  {base}/{id}              detail
 *   POST {base}                   create            -> the new detail
 *   PUT  {base}/{id}              update (whole row) -> the detail
 *   POST {base}/{id}/archive      archive            -> the detail
 *   POST {base}/{id}/unarchive    unarchive          -> the detail
 *
 * Usage for a new entity:
 *   export const brands = createCrud<BrandListItem, BrandDetail, BrandRequest>({
 *     key: ['masterdata', 'brands'], basePath: '/masterdata/brands' })
 * then `brands.fetchList`, `brands.useDetail(id)`, `brands.useArchiveActions()`, and the <ListPage> / <EntityDrawer>
 * (with `useDrawerSelection(brands)` to open / close the drawer).
 *
 * Cache keys: `[...key, 'list', query]`, `[...key, 'detail', id]`. Any change invalidates everything under `key`,
 * so lists, details and the drop-down options of that entity all refresh.
 */
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../api/client'
import type { Page } from './listQuery'

export interface CrudConfig {
  /** root of the cache keys, e.g. ['masterdata', 'products'] */
  key: readonly string[]
  /** URL after /api, e.g. '/masterdata/products' */
  basePath: string
}

export function createCrud<ListItem, Detail, Request>({ key, basePath }: CrudConfig) {
  const fetchList = (query: string, signal?: AbortSignal) =>
    api.get<Page<ListItem> | ListItem[]>(`${basePath}?${query}`, { signal })

  const fetchDetail = (id: number, signal?: AbortSignal) => api.get<Detail>(`${basePath}/${id}`, { signal })

  return {
    key,
    basePath,
    fetchList,
    fetchDetail,
    create: (body: Request) => api.post<Detail>(basePath, body),
    update: (id: number, body: Request) => api.put<Detail>(`${basePath}/${id}`, body),
    archive: (id: number) => api.post<Detail>(`${basePath}/${id}/archive`),
    unarchive: (id: number) => api.post<Detail>(`${basePath}/${id}/unarchive`),

    /**
     * The detail of one row, for the edit form. Not kept in the cache once the form is closed (gcTime 0), so the
     * next opening always shows what is in the database now.
     */
    useDetail(id: number | null, enabled = true) {
      return useQuery({
        queryKey: [...key, 'detail', id],
        queryFn: ({ signal }) => fetchDetail(id as number, signal),
        enabled: enabled && id !== null,
        gcTime: 0,
      })
    },

    /** The whole list (status all), for drop-downs: small tables only (units, TVA, levels, depots...). */
    useAllRows(extraQuery = 'status=all') {
      return useQuery({
        queryKey: [...key, 'options', extraQuery],
        queryFn: ({ signal }) => fetchList(extraQuery, signal) as Promise<ListItem[]>,
        staleTime: 30_000,
      })
    },

    /**
     * archive / unarchive for <ListPage archive={...}>: call the API, then refresh every list and detail of the
     * entity (also `refresh()`, for the drawer's onSaved). A refused archive (IN_USE ...) throws the ApiError: the list page shows it.
     */
    useArchiveActions() {
      const queryClient = useQueryClient()
      const refresh = () => queryClient.invalidateQueries({ queryKey: key })
      return {
        /** refreshes the lists after a save made outside (the drawer's onSaved) */
        refresh,
        archive: async (id: number) => {
          await api.post<Detail>(`${basePath}/${id}/archive`)
          await refresh()
        },
        unarchive: async (id: number) => {
          await api.post<Detail>(`${basePath}/${id}/unarchive`)
          await refresh()
        },
      }
    },
  }
}

export type Crud<ListItem, Detail, Request> = ReturnType<typeof createCrud<ListItem, Detail, Request>>
