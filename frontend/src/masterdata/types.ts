/**
 * The JSON shapes of /api/masterdata/* and /api/settings/* (see the DTO classes in the backend, report 13).
 * Numbers (BigDecimal) arrive as JSON numbers. Dates are 'YYYY-MM-DD', timestamps ISO strings.
 */

// ---------- reference data ----------

export interface TaxRate {
  id: number
  code: string
  name: string
  /** percent: 19, 9, 0 */
  rate: number
  active: boolean
}
export interface TaxRateRequest {
  code: string
  name: string
  rate: number
}

export interface Unit {
  id: number
  code: string
  nameFr: string
  nameAr: string | null
  active: boolean
}
export interface UnitRequest {
  code: string
  nameFr: string
  nameAr?: string | null
}

export interface PriceLevel {
  id: number
  name: string
  sortOrder: number
  isDefault: boolean
  active: boolean
}
export interface PriceLevelRequest {
  name: string
  sortOrder?: number | null
  isDefault?: boolean
}

export interface Family {
  id: number
  name: string
  parentId: number | null
  active: boolean
}
export interface FamilyRequest {
  name: string
  parentId?: number | null
}
export interface FamilyNode {
  id: number
  name: string
  parentId: number | null
  active: boolean
  children: FamilyNode[]
}

// ---------- products ----------

export interface ProductListItem {
  id: number
  code: string
  barcode: string | null
  nameFr: string
  nameAr: string | null
  familyId: number | null
  familyName: string | null
  baseUnitId: number
  baseUnitCode: string
  taxRateId: number
  taxRate: number
  active: boolean
  /** only with masterdata.cost.view */
  costPrice?: number
}

export interface Packaging {
  id: number
  name: string
  qtyPerPackage: number
  barcode: string | null
  active: boolean
}
export interface PackagingRequest {
  name: string
  qtyPerPackage: number
  barcode?: string | null
}

export interface ProductDetail {
  id: number
  code: string
  barcode: string | null
  nameFr: string
  nameAr: string | null
  familyId: number | null
  familyName: string | null
  baseUnitId: number
  baseUnitCode: string
  taxRateId: number
  taxRateCode: string
  taxRate: number
  minStock: number | null
  trackLots: boolean
  trackExpiry: boolean
  notes: string | null
  active: boolean
  /** ABSENT unless the user has masterdata.cost.view */
  costPrice?: number
  packagings: Packaging[]
  createdAt: string
  updatedAt: string
  /** optimistic locking (V22): sent back by the PUT; another value = 409 STALE_VERSION */
  version: number
}

export interface ProductRequest {
  code: string
  barcode?: string | null
  nameFr: string
  nameAr?: string | null
  familyId?: number | null
  baseUnitId: number
  taxRateId: number
  minStock?: number | null
  trackLots?: boolean
  trackExpiry?: boolean
  notes?: string | null
  /** PUT only: the version of the loaded row (optimistic locking, V22) */
  version?: number
}

export interface PriceValue {
  priceLevelId: number
  /** the stored price, null if none */
  priceHt: number | null
  /** the price a document line would use (stored, or base x quantity for a packaging); null if none */
  effectivePriceHt: number | null
}
export interface PriceRow {
  /** null = the base unit */
  packagingId: number | null
  name: string
  qtyPerPackage: number
  prices: PriceValue[]
}
export interface PriceLevelColumn {
  id: number
  name: string
  isDefault: boolean
}
export interface PriceGrid {
  productId: number
  levels: PriceLevelColumn[]
  rows: PriceRow[]
  /** the PRODUCT's version (the grid is part of the product, V22): sent back by the PUT of the grid */
  version: number
}
export interface PriceCell {
  priceLevelId: number
  packagingId: number | null
  priceHt: number
}

// ---------- customers and suppliers ----------

export interface PartnerListItem {
  id: number
  code: string
  name: string
  phone: string | null
  wilaya: string | null
  /** customers only */
  priceLevelId: number | null
  /** customers only; null = no limit */
  creditLimit: number | null
  active: boolean
}

interface PartnerFields {
  code: string
  name: string
  contactName: string | null
  address: string | null
  wilaya: string | null
  commune: string | null
  phone: string | null
  phone2: string | null
  email: string | null
  rc: string | null
  nif: string | null
  nis: string | null
  ai: string | null
  paymentTermsDays: number
  notes: string | null
  active: boolean
  createdAt: string
  updatedAt: string
  /** optimistic locking (V22): sent back by the PUT; another value = 409 STALE_VERSION */
  version: number
}

export type TaxRegime = 'NORMAL' | 'IFU'

export interface CustomerDetail extends PartnerFields {
  id: number
  taxRegime: TaxRegime
  tvaExempt: boolean
  priceLevelId: number
  creditLimit: number | null
  counterCustomer: boolean
}
export interface SupplierDetail extends PartnerFields {
  id: number
}

export interface CustomerRequest {
  code: string
  name: string
  contactName?: string | null
  address?: string | null
  wilaya?: string | null
  commune?: string | null
  phone?: string | null
  phone2?: string | null
  email?: string | null
  rc?: string | null
  nif?: string | null
  nis?: string | null
  ai?: string | null
  taxRegime?: TaxRegime
  tvaExempt?: boolean
  priceLevelId?: number | null
  creditLimit?: number | null
  paymentTermsDays?: number | null
  notes?: string | null
  /** PUT only: the version of the loaded row (optimistic locking, V22) */
  version?: number
}
export type SupplierRequest = Omit<CustomerRequest, 'taxRegime' | 'tvaExempt' | 'priceLevelId' | 'creditLimit'>

// ---------- settings ----------

export interface CompanySettings {
  id: number
  legalName: string
  tradeName: string | null
  legalForm: string | null
  address: string | null
  wilaya: string | null
  commune: string | null
  phone: string | null
  email: string | null
  rc: string | null
  nif: string | null
  nis: string | null
  ai: string | null
  rib: string | null
  bankName: string | null
  taxRegime: TaxRegime
  /** stock may go below 0 (BLUEPRINT Group 5); PUT = the whole object, so it is ALWAYS sent */
  allowNegativeStock: boolean
  /** highest line / global discount % without sales.price_override (report 17); ALWAYS sent (left out = 0) */
  maxDiscountPct: number
  /** default language of the printed documents (report 18); ALWAYS sent (left out = FR) */
  documentLanguage: 'FR' | 'AR' | 'BILINGUAL'
  /** share capital printed on the documents (V15); null = not printed; ALWAYS sent (left out = none) */
  capitalSocial: number | null
  /** read-only: a logo was uploaded (own endpoints /settings/company/logo) */
  hasLogo: boolean
  /** read-only (DZD in v1) */
  currency: string
  updatedAt: string
  /** optimistic locking (V22): sent back by the PUT; another value = 409 STALE_VERSION */
  version: number
}
export type CompanySettingsRequest = Omit<CompanySettings, 'id' | 'currency' | 'updatedAt' | 'hasLogo'>

export interface DepotRow {
  id: number
  code: string
  name: string
  address: string | null
  wilaya: string | null
  phone: string | null
  active: boolean
}
export interface DepotRequest {
  code: string
  name: string
  address?: string | null
  wilaya?: string | null
  phone?: string | null
}

export interface StampDutyBracket {
  id: number
  validFrom: string
  amountFrom: number
  /** null = no limit */
  amountTo: number | null
  ratePct: number
  minAmount: number
  active: boolean
}
export interface StampDutyRequest {
  validFrom: string
  amountFrom?: number | null
  amountTo?: number | null
  ratePct: number
  minAmount?: number | null
}

// ---------- import ----------

export type ImportType = 'products' | 'customers' | 'suppliers'
export type OnExisting = 'error' | 'update'

export interface ImportRowError {
  /** the row number as seen in Excel (header = 1) */
  row: number
  /** the column header as written in the file */
  column: string
  code: string
  params: Record<string, unknown>
}

export interface ImportReport {
  type: string
  mode: 'preview' | 'commit'
  onExisting: OnExisting
  totalRows: number
  toCreate: number
  toUpdate: number
  rowsWithErrors: number
  errorCount: number
  errors: ImportRowError[]
  errorsTruncated: boolean
  newFamilies: string[]
  committed: boolean
}
