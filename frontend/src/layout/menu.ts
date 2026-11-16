import { hasAnyPermissionIn } from '../auth/permissions'

/**
 * The areas of the side menu. An area is shown if the user has at least one permission whose code starts with
 * one of its prefixes (codes: Permission.java in the backend). The dashboard has no prefix: always shown.
 * A new area = one line here + its texts menu.<key> in fr.json / ar.json.
 */
export interface MenuArea {
  key: string
  /** URL of the area */
  path: string
  /** translation key of the label */
  labelKey: string
  /** permission code prefixes; empty = always visible */
  permissionPrefixes: readonly string[]
  /**
   * Sub-entries (screens) of the area. Each one is visible only with its own permission. An area with no visible
   * sub-entry is a plain link to the area page (a placeholder "à venir" until it has screens).
   */
  children?: readonly MenuEntry[]
}

/** A screen inside an area: /app/masterdata/products, shown if the user has `permission` (an exact code). */
export interface MenuEntry {
  key: string
  path: string
  /** translation key of the label */
  labelKey: string
  /** exact permission code, e.g. 'masterdata.view' */
  permission: string
  /** more permissions needed too (Valorisation: stock.view AND masterdata.cost.view) */
  alsoRequires?: readonly string[]
  /** other permissions that are enough instead of `permission` (Caisses: treasury.view OR treasury.cash_session) */
  orPermissions?: readonly string[]
}

export const MENU_AREAS: readonly MenuArea[] = [
  { key: 'dashboard', path: '/app', labelKey: 'menu.dashboard', permissionPrefixes: [] },
  {
    key: 'sales',
    path: '/app/sales',
    labelKey: 'menu.sales',
    permissionPrefixes: ['sales.'],
    children: [
      { key: 'proformas', path: '/app/sales/proformas', labelKey: 'menuEntries.proformas', permission: 'sales.view' },
      { key: 'deliveries', path: '/app/sales/deliveries', labelKey: 'menuEntries.deliveries', permission: 'sales.view' },
      { key: 'sales-invoices', path: '/app/sales/invoices', labelKey: 'menuEntries.salesInvoices', permission: 'sales.view' },
      { key: 'sales-credit-notes', path: '/app/sales/credit-notes', labelKey: 'menuEntries.salesCreditNotes', permission: 'sales.view' },
      { key: 'counter', path: '/app/sales/counter', labelKey: 'menuEntries.counter', permission: 'sales.counter' },
    ],
  },
  {
    key: 'purchases',
    path: '/app/purchases',
    labelKey: 'menu.purchases',
    permissionPrefixes: ['purchases.'],
    children: [
      { key: 'orders', path: '/app/purchases/orders', labelKey: 'menuEntries.orders', permission: 'purchases.view' },
      { key: 'receipts', path: '/app/purchases/receipts', labelKey: 'menuEntries.receipts', permission: 'purchases.view' },
      { key: 'invoices', path: '/app/purchases/invoices', labelKey: 'menuEntries.purchaseInvoices', permission: 'purchases.view' },
      { key: 'credit-notes', path: '/app/purchases/credit-notes', labelKey: 'menuEntries.purchaseCreditNotes', permission: 'purchases.view' },
    ],
  },
  {
    key: 'stock',
    path: '/app/stock',
    labelKey: 'menu.stock',
    permissionPrefixes: ['stock.'],
    children: [
      { key: 'levels', path: '/app/stock/levels', labelKey: 'menuEntries.stockLevels', permission: 'stock.view' },
      { key: 'card', path: '/app/stock/card', labelKey: 'menuEntries.stockCard', permission: 'stock.view' },
      {
        key: 'valuation',
        path: '/app/stock/valuation',
        labelKey: 'menuEntries.valuation',
        permission: 'stock.view',
        alsoRequires: ['masterdata.cost.view'],
      },
      { key: 'transfers', path: '/app/stock/transfers', labelKey: 'menuEntries.transfers', permission: 'stock.view' },
      { key: 'counts', path: '/app/stock/counts', labelKey: 'menuEntries.counts', permission: 'stock.view' },
    ],
  },
  {
    key: 'payments',
    path: '/app/payments',
    labelKey: 'menu.payments',
    permissionPrefixes: ['payments.', 'treasury.', 'reports.finance'],
    children: [
      { key: 'payment-receipts', path: '/app/payments/receipts', labelKey: 'menuEntries.paymentReceipts', permission: 'payments.view' },
      { key: 'payment-disbursements', path: '/app/payments/disbursements', labelKey: 'menuEntries.paymentDisbursements', permission: 'payments.view' },
      { key: 'instruments', path: '/app/payments/instruments', labelKey: 'menuEntries.instruments', permission: 'payments.view' },
      { key: 'cash', path: '/app/payments/cash', labelKey: 'menuEntries.cash', permission: 'treasury.view', orPermissions: ['treasury.cash_session'] },
      { key: 'treasury-accounts', path: '/app/payments/accounts', labelKey: 'menuEntries.treasuryAccounts', permission: 'treasury.view' },
      { key: 'statements', path: '/app/payments/statements', labelKey: 'menuEntries.statements', permission: 'payments.view' },
      { key: 'receivables', path: '/app/payments/receivables', labelKey: 'menuEntries.receivables', permission: 'reports.finance' },
      { key: 'payables', path: '/app/payments/payables', labelKey: 'menuEntries.payables', permission: 'reports.finance' },
    ],
  },
  {
    key: 'reports',
    path: '/app/reports',
    labelKey: 'menu.reports',
    // the purchase report needs purchases.view only (report 23): a storekeeper sees Rapports > Achats
    permissionPrefixes: ['reports.', 'purchases.view'],
    children: [
      { key: 'sales-report', path: '/app/reports/sales', labelKey: 'menuEntries.salesReport', permission: 'reports.sales' },
      {
        key: 'margins-report',
        path: '/app/reports/margins',
        labelKey: 'menuEntries.marginsReport',
        permission: 'reports.margins',
        alsoRequires: ['masterdata.cost.view'],
      },
      { key: 'purchases-report', path: '/app/reports/purchases', labelKey: 'menuEntries.purchasesReport', permission: 'purchases.view' },
      { key: 'stock-moves-report', path: '/app/reports/stock-moves', labelKey: 'menuEntries.stockMovesReport', permission: 'reports.stock' },
      { key: 'cash-journal', path: '/app/reports/cash-journal', labelKey: 'menuEntries.cashJournal', permission: 'reports.finance' },
      { key: 'accounting-export', path: '/app/reports/accounting', labelKey: 'menuEntries.accountingExport', permission: 'reports.accounting_export' },
    ],
  },
  {
    key: 'masterdata',
    path: '/app/masterdata',
    labelKey: 'menu.masterdata',
    permissionPrefixes: ['masterdata.'],
    children: [
      { key: 'products', path: '/app/masterdata/products', labelKey: 'menuEntries.products', permission: 'masterdata.view' },
      { key: 'families', path: '/app/masterdata/families', labelKey: 'menuEntries.families', permission: 'masterdata.view' },
      { key: 'customers', path: '/app/masterdata/customers', labelKey: 'menuEntries.customers', permission: 'masterdata.view' },
      { key: 'suppliers', path: '/app/masterdata/suppliers', labelKey: 'menuEntries.suppliers', permission: 'masterdata.view' },
      { key: 'reference-data', path: '/app/masterdata/reference-data', labelKey: 'menuEntries.referenceData', permission: 'masterdata.view' },
    ],
  },
  {
    key: 'settings',
    path: '/app/settings',
    labelKey: 'menu.settings',
    permissionPrefixes: ['platform.'],
    children: [
      { key: 'company', path: '/app/settings/company', labelKey: 'menuEntries.company', permission: 'platform.settings.edit', orPermissions: ['platform.settings.view'] },
      { key: 'depots', path: '/app/settings/depots', labelKey: 'menuEntries.depots', permission: 'platform.settings.edit', orPermissions: ['platform.settings.view'] },
      { key: 'stamp-duty', path: '/app/settings/stamp-duty', labelKey: 'menuEntries.stampDuty', permission: 'platform.settings.edit', orPermissions: ['platform.settings.view'] },
      { key: 'users', path: '/app/settings/users', labelKey: 'menuEntries.users', permission: 'platform.users.manage' },
      { key: 'roles', path: '/app/settings/roles', labelKey: 'menuEntries.roles', permission: 'platform.users.manage' },
      { key: 'audit', path: '/app/settings/audit', labelKey: 'menuEntries.audit', permission: 'platform.audit.view' },
    ],
  },
]

export function canSeeArea(area: MenuArea, permissions: readonly string[]): boolean {
  return area.permissionPrefixes.length === 0 || hasAnyPermissionIn(permissions, area.permissionPrefixes)
}

/** The areas this user may see, in menu order. */
export function visibleMenuAreas(permissions: readonly string[]): MenuArea[] {
  return MENU_AREAS.filter((area) => canSeeArea(area, permissions))
}

/** The area a URL belongs to, for the selected menu entry. The dashboard is only "/app" itself. */
export function areaOfPath(pathname: string): MenuArea | undefined {
  return MENU_AREAS.find(
    (area) => pathname === area.path || (area.key !== 'dashboard' && pathname.startsWith(area.path + '/')),
  )
}

/** The sub-entries of an area this user may see (empty for an area without sub-entries or without permission). */
export function visibleEntries(area: MenuArea, permissions: readonly string[]): MenuEntry[] {
  return (area.children ?? []).filter(
    (entry) =>
      (permissions.includes(entry.permission) || (entry.orPermissions ?? []).some((code) => permissions.includes(code))) &&
      (entry.alsoRequires ?? []).every((code) => permissions.includes(code)),
  )
}

/** The sub-entry a URL belongs to ("/app/masterdata/products/12" -> products), for the selected menu item. */
export function entryOfPath(pathname: string): MenuEntry | undefined {
  return MENU_AREAS.flatMap((area) => area.children ?? []).find(
    (entry) => pathname === entry.path || pathname.startsWith(entry.path + '/'),
  )
}
