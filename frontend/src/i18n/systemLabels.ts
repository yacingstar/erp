/**
 * Display names of the rows the system creates at onboarding (backend TenantOnboarding / SystemRole), in the
 * interface language. The database keeps the French text; only what the screen SHOWS changes.
 *
 * A row is translated only when its name is still exactly the seeded one (so a renamed row shows the user's name)
 * and, when the screen knows its code, the code is the seeded one too. Price levels have no code: name only.
 *
 * Never use these in an edit form: the translation would be saved over the stored name.
 */
import i18n from './index'

interface Seed {
  name: string
  code?: string
  key: string
}

const SEEDS = {
  role: [
    { code: 'OWNER', name: 'Propriétaire', key: 'roles.owner' },
    { code: 'MANAGER', name: 'Gérant', key: 'roles.manager' },
    { code: 'CASHIER', name: 'Caissier', key: 'roles.cashier' },
    { code: 'STOREKEEPER', name: 'Magasinier', key: 'roles.storekeeper' },
    { code: 'SALES', name: 'Commercial', key: 'roles.sales' },
  ],
  priceLevel: [
    { name: 'Gros', key: 'priceLevels.wholesale' },
    { name: 'Demi-gros', key: 'priceLevels.semiWholesale' },
    { name: 'Détail', key: 'priceLevels.retail' },
  ],
  customer: [{ code: 'COMPTOIR', name: 'Client comptoir', key: 'customers.counter' }],
  account: [{ code: 'CAISSE', name: 'Caisse principale', key: 'accounts.mainCashBox' }],
  depot: [{ code: 'PRIN', name: 'Dépôt principal', key: 'depots.main' }],
  unit: [
    { code: 'PCS', name: 'Pièce', key: 'units.pcs' },
    { code: 'KG', name: 'Kilogramme', key: 'units.kg' },
    { code: 'L', name: 'Litre', key: 'units.l' },
    { code: 'M', name: 'Mètre', key: 'units.m' },
  ],
  taxRate: [
    { code: 'TVA19', name: 'TVA 19%', key: 'taxRates.tva19' },
    { code: 'TVA9', name: 'TVA 9%', key: 'taxRates.tva9' },
    { code: 'EXO', name: 'Exonéré', key: 'taxRates.exempt' },
  ],
} satisfies Record<string, Seed[]>

export type SystemKind = keyof typeof SEEDS

/** The name to show: ours for an untouched seeded row, otherwise the stored one. */
export function systemName(kind: SystemKind, name: string, code?: string | null): string {
  const seed = (SEEDS[kind] as Seed[]).find((s) => s.name === name && (!code || !s.code || s.code === code))
  return seed === undefined ? name : i18n.t(`systemLabels.${seed.key}`)
}

/** "CODE — name", the usual label of a depot, customer or treasury account in a list. */
export function codeAndName(kind: SystemKind, row: { code: string; name: string }): string {
  return `${row.code} — ${systemName(kind, row.name, row.code)}`
}

const SEEDED_UNIT_CODES = SEEDS.unit.map((s) => s.code)

/** A unit code next to a quantity ("PCS" reads "pcs" in English). A user's own code is left as it is. */
export function unitCode(code: string): string {
  return SEEDED_UNIT_CODES.includes(code) ? i18n.t(`systemLabels.unitCodes.${code}`) : code
}
