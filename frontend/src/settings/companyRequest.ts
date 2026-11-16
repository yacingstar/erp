import type { CompanySettings, CompanySettingsRequest } from '../masterdata/types'

/** The logo limits of the backend (report 18): PNG or JPEG, at most 500 KB (512 000 bytes). */
export const LOGO_MAX_BYTES = 512_000
export const LOGO_TYPES = ['image/png', 'image/jpeg']

/**
 * The settings sent by "Enregistrer". PUT = the WHOLE object: a field left out is reset by the server (stock négatif
 * → off, remise max → 0, langue → FR, capital → none), so EVERY field is sent, with the form's value or the loaded one.
 */
export function companyRequest(values: Partial<CompanySettingsRequest>, company: CompanySettings): CompanySettingsRequest {
  const merged = { ...company, ...values }
  return {
    legalName: merged.legalName,
    tradeName: merged.tradeName ?? null,
    legalForm: merged.legalForm ?? null,
    address: merged.address ?? null,
    wilaya: merged.wilaya ?? null,
    commune: merged.commune ?? null,
    phone: merged.phone ?? null,
    email: merged.email ?? null,
    rc: merged.rc ?? null,
    nif: merged.nif ?? null,
    nis: merged.nis ?? null,
    ai: merged.ai ?? null,
    rib: merged.rib ?? null,
    bankName: merged.bankName ?? null,
    taxRegime: merged.taxRegime,
    allowNegativeStock: merged.allowNegativeStock === true,
    maxDiscountPct: merged.maxDiscountPct ?? 0,
    documentLanguage: merged.documentLanguage ?? 'FR',
    capitalSocial: merged.capitalSocial ?? null,
    // the version the form was loaded with (optimistic locking, V22), never a typed value
    version: company.version,
  }
}
