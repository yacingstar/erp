/**
 * Every call of the master-data and settings screens, in one place. The common calls come from createCrud
 * (crud/createCrud.ts); here are the entities, plus what is special: family tree, packagings, price grid, import.
 * Permission of each endpoint: see report 13 (masterdata.view / masterdata.edit / masterdata.prices.edit /
 * platform.settings.edit); the screens hide what the user may not do, the backend checks again.
 */
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../api/client'
import { createCrud } from '../crud/createCrud'
import type {
  CompanySettings,
  CompanySettingsRequest,
  CustomerDetail,
  CustomerRequest,
  DepotRequest,
  DepotRow,
  Family,
  FamilyNode,
  FamilyRequest,
  ImportReport,
  ImportType,
  OnExisting,
  Packaging,
  PackagingRequest,
  PartnerListItem,
  PriceCell,
  PriceGrid,
  PriceLevel,
  PriceLevelRequest,
  ProductDetail,
  ProductListItem,
  ProductRequest,
  StampDutyBracket,
  StampDutyRequest,
  SupplierDetail,
  SupplierRequest,
  TaxRate,
  TaxRateRequest,
  Unit,
  UnitRequest,
} from './types'

// ---------- master data ----------

export const taxRates = createCrud<TaxRate, TaxRate, TaxRateRequest>({
  key: ['masterdata', 'tax-rates'],
  basePath: '/masterdata/tax-rates',
})

export const units = createCrud<Unit, Unit, UnitRequest>({
  key: ['masterdata', 'units'],
  basePath: '/masterdata/units',
})

export const priceLevels = createCrud<PriceLevel, PriceLevel, PriceLevelRequest>({
  key: ['masterdata', 'price-levels'],
  basePath: '/masterdata/price-levels',
})

export const families = createCrud<Family, Family, FamilyRequest>({
  key: ['masterdata', 'families'],
  basePath: '/masterdata/families',
})

export const products = createCrud<ProductListItem, ProductDetail, ProductRequest>({
  key: ['masterdata', 'products'],
  basePath: '/masterdata/products',
})

export const customers = createCrud<PartnerListItem, CustomerDetail, CustomerRequest>({
  key: ['masterdata', 'customers'],
  basePath: '/masterdata/customers',
})

export const suppliers = createCrud<PartnerListItem, SupplierDetail, SupplierRequest>({
  key: ['masterdata', 'suppliers'],
  basePath: '/masterdata/suppliers',
})

// ---------- settings ----------

export const depots = createCrud<DepotRow, DepotRow, DepotRequest>({
  key: ['settings', 'depots'],
  basePath: '/settings/depots',
})

export const stampDuty = createCrud<StampDutyBracket, StampDutyBracket, StampDutyRequest>({
  key: ['settings', 'stamp-duty'],
  basePath: '/settings/stamp-duty-brackets',
})

export const COMPANY_KEY = ['settings', 'company'] as const

export function useCompanySettings() {
  return useQuery({
    queryKey: COMPANY_KEY,
    queryFn: ({ signal }) => api.get<CompanySettings>('/settings/company', { signal }),
    gcTime: 0, // the form always starts from what the database holds now
  })
}

export function useSaveCompanySettings() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (body: CompanySettingsRequest) => api.put<CompanySettings>('/settings/company', body),
    onSuccess: (saved) => queryClient.setQueryData(COMPANY_KEY, saved),
  })
}

// ---------- families (tree) ----------

/** The family tree, archived ones included (they are disabled in the pickers). */
export function useFamilyTree(status: 'active' | 'archived' | 'all' = 'all') {
  return useQuery({
    queryKey: [...families.key, 'tree', status],
    queryFn: ({ signal }) => api.get<FamilyNode[]>(`/masterdata/families/tree?status=${status}`, { signal }),
    staleTime: 30_000,
  })
}

// ---------- packagings ----------

/** Create / update / archive / unarchive the packagings of one product; every change refreshes the product. */
export function usePackagingMutations(productId: number) {
  const queryClient = useQueryClient()
  const base = `${products.basePath}/${productId}/packagings`
  const refresh = () => queryClient.invalidateQueries({ queryKey: products.key })
  return {
    create: useMutation({ mutationFn: (body: PackagingRequest) => api.post<Packaging>(base, body), onSuccess: refresh }),
    update: useMutation({
      mutationFn: (v: { id: number; body: PackagingRequest }) => api.put<Packaging>(`${base}/${v.id}`, v.body),
      onSuccess: refresh,
    }),
    archive: useMutation({ mutationFn: (id: number) => api.post<Packaging>(`${base}/${id}/archive`), onSuccess: refresh }),
    unarchive: useMutation({ mutationFn: (id: number) => api.post<Packaging>(`${base}/${id}/unarchive`), onSuccess: refresh }),
  }
}

// ---------- price grid ----------

export function usePriceGrid(productId: number) {
  return useQuery({
    queryKey: [...products.key, 'prices', productId],
    queryFn: ({ signal }) => api.get<PriceGrid>(`${products.basePath}/${productId}/prices`, { signal }),
    gcTime: 0,
  })
}

/** PUT the whole grid: the cells that have a price are stored, the others are removed. */
export function useSavePrices(productId: number) {
  const queryClient = useQueryClient()
  return useMutation({
    // the PRODUCT's version read with the grid (V22): 409 STALE_VERSION if the product / grid changed meanwhile
    mutationFn: ({ prices, version }: { prices: PriceCell[]; version: number }) =>
      api.put<void>(`${products.basePath}/${productId}/prices`, { prices, version }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: products.key }),
  })
}

// ---------- import ----------

/** Where the template of a type is downloaded (a plain link: the session cookie is sent by the browser). */
export function templateUrl(type: ImportType): string {
  return `/api/masterdata/import/templates/${type}.xlsx`
}

/**
 * Sends the file. mode 'preview' checks everything and writes nothing; 'commit' writes (all or nothing) and is
 * refused with 400 IMPORT_HAS_ERRORS (details.report) if any row is wrong.
 */
export function importFile(
  type: ImportType,
  file: File,
  mode: 'preview' | 'commit',
  onExisting: OnExisting,
): Promise<ImportReport> {
  const form = new FormData()
  form.append('file', file)
  return api.upload<ImportReport>(`/masterdata/import/${type}?mode=${mode}&onExisting=${onExisting}`, form)
}

/** The cache root of what an import changes (the list of that type is refreshed after a commit). */
export const IMPORT_REFRESH_KEYS: Record<ImportType, readonly string[]> = {
  products: products.key,
  customers: customers.key,
  suppliers: suppliers.key,
}
