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
}

export const MENU_AREAS: readonly MenuArea[] = [
  { key: 'dashboard', path: '/app', labelKey: 'menu.dashboard', permissionPrefixes: [] },
  { key: 'sales', path: '/app/sales', labelKey: 'menu.sales', permissionPrefixes: ['sales.'] },
  { key: 'purchases', path: '/app/purchases', labelKey: 'menu.purchases', permissionPrefixes: ['purchases.'] },
  { key: 'stock', path: '/app/stock', labelKey: 'menu.stock', permissionPrefixes: ['stock.'] },
  {
    key: 'payments',
    path: '/app/payments',
    labelKey: 'menu.payments',
    permissionPrefixes: ['payments.', 'treasury.'],
  },
  { key: 'masterdata', path: '/app/masterdata', labelKey: 'menu.masterdata', permissionPrefixes: ['masterdata.'] },
  { key: 'settings', path: '/app/settings', labelKey: 'menu.settings', permissionPrefixes: ['platform.'] },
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
