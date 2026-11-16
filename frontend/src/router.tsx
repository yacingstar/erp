import type { ComponentType } from 'react'
import { createBrowserRouter, Navigate } from 'react-router'
import { RequireCompany } from './auth/RequireCompany'
import { RequirePermission } from './auth/RequirePermission'
import { RequireSession } from './auth/RequireSession'
import { FullPageSpin } from './components/FullPageSpin'

/**
 * Lazy page: its code (and the antd components only it uses) is a separate file, downloaded the first time the
 * route is opened. So the first download is small (see the build output: one chunk per page).
 */
function page(load: () => Promise<{ default: ComponentType }>) {
  return async () => ({ Component: (await load()).default })
}

/**
 * URLs of the app:
 *   /login            public
 *   /select-company   needs a session
 *   /choose-password  needs a session; the ONLY page while me.user.mustChangePassword (temporary password)
 *   /app/...          needs a session AND a current company (frame: AppLayout)
 *   /app/masterdata/* needs masterdata.view; /app/settings/* needs platform.settings.edit (RequirePermission),
 *   except /app/settings/users and /roles: platform.users.manage
 * A new screen = one line here (lazy) + one entry in layout/menu.ts + its texts in fr.json / ar.json.
 */
export const router = createBrowserRouter([
  {
    hydrateFallbackElement: <FullPageSpin />, // shown while the first lazy page loads
    children: [
      { index: true, element: <Navigate to="/app" replace /> },
      { path: 'login', lazy: page(() => import('./pages/LoginPage')) },
      {
        element: <RequireSession />,
        children: [
          { path: 'select-company', lazy: page(() => import('./pages/SelectCompanyPage')) },
          // first login with a temporary password: the only page until it is changed (RequireSession)
          { path: 'choose-password', lazy: page(() => import('./pages/ChoosePasswordPage')) },
          {
            element: <RequireCompany />,
            children: [
              // the counter screen is FULL SCREEN (no side menu): its own route, more specific than /app/sales/...
              {
                path: 'app/sales/counter',
                element: <RequirePermission code="sales.counter" />,
                children: [{ index: true, lazy: page(() => import('./sales/CounterPage')) }],
              },
              {
                path: 'app',
                lazy: page(() => import('./layout/AppLayout')),
                children: [
                  { index: true, lazy: page(() => import('./pages/DashboardPage')) },
                  { path: 'change-password', lazy: page(() => import('./pages/ChangePasswordPage')) },
                  {
                    path: 'masterdata',
                    children: [
                      // /app/masterdata itself: goes to the first screen the user may see
                      { index: true, lazy: page(() => import('./pages/AreaPlaceholderPage')) },
                      {
                        element: <RequirePermission code="masterdata.view" />,
                        children: [
                          { path: 'products', lazy: page(() => import('./masterdata/ProductsPage')) },
                          { path: 'families', lazy: page(() => import('./masterdata/FamiliesPage')) },
                          { path: 'customers', lazy: page(() => import('./masterdata/CustomersPage')) },
                          { path: 'suppliers', lazy: page(() => import('./masterdata/SuppliersPage')) },
                          { path: 'reference-data', lazy: page(() => import('./masterdata/ReferenceDataPage')) },
                        ],
                      },
                    ],
                  },
                  {
                    path: 'settings',
                    children: [
                      { index: true, lazy: page(() => import('./pages/AreaPlaceholderPage')) },
                      {
                        // reading needs platform.settings.view (a Gérant: read-only screens) or .edit (V22)
                        element: <RequirePermission anyOf={['platform.settings.view', 'platform.settings.edit']} />,
                        children: [
                          { path: 'company', lazy: page(() => import('./settings/CompanyPage')) },
                          { path: 'depots', lazy: page(() => import('./settings/DepotsPage')) },
                          { path: 'stamp-duty', lazy: page(() => import('./settings/StampDutyPage')) },
                        ],
                      },
                      {
                        element: <RequirePermission code="platform.audit.view" />,
                        children: [{ path: 'audit', lazy: page(() => import('./settings/AuditPage')) }],
                      },
                      {
                        element: <RequirePermission code="platform.users.manage" />,
                        children: [
                          { path: 'users', lazy: page(() => import('./settings/UsersPage')) },
                          { path: 'roles', lazy: page(() => import('./settings/RolesPage')) },
                        ],
                      },
                    ],
                  },
                  {
                    path: 'sales',
                    children: [
                      { index: true, lazy: page(() => import('./pages/AreaPlaceholderPage')) },
                      {
                        element: <RequirePermission code="sales.view" />,
                        children: [
                          // :kind = proformas | deliveries | invoices | credit-notes; :id = a number or "new"
                          { path: ':kind', lazy: page(() => import('./sales/SalesListPage')) },
                          { path: ':kind/:id', lazy: page(() => import('./sales/SalesEditorPage')) },
                        ],
                      },
                    ],
                  },
                  {
                    path: 'purchases',
                    children: [
                      { index: true, lazy: page(() => import('./pages/AreaPlaceholderPage')) },
                      {
                        element: <RequirePermission code="purchases.view" />,
                        children: [
                          // :kind = orders | receipts | invoices | credit-notes; :id = a number or "new"
                          { path: ':kind', lazy: page(() => import('./purchases/PurchaseListPage')) },
                          { path: ':kind/:id', lazy: page(() => import('./purchases/PurchaseEditorPage')) },
                        ],
                      },
                    ],
                  },
                  {
                    path: 'stock',
                    children: [
                      { index: true, lazy: page(() => import('./pages/AreaPlaceholderPage')) },
                      {
                        element: <RequirePermission code="stock.view" />,
                        children: [
                          { path: 'levels', lazy: page(() => import('./stock/StockLevelsPage')) },
                          { path: 'card', lazy: page(() => import('./stock/StockCardPage')) },
                          {
                            element: <RequirePermission code="masterdata.cost.view" />,
                            children: [{ path: 'valuation', lazy: page(() => import('./stock/ValuationPage')) }],
                          },
                          {
                            path: 'transfers',
                            lazy: async () => ({ Component: (await import('./stock/StockDocumentListPages')).TransferListPage }),
                          },
                          { path: 'transfers/:id', lazy: page(() => import('./stock/TransferEditorPage')) },
                          {
                            path: 'counts',
                            lazy: async () => ({ Component: (await import('./stock/StockDocumentListPages')).CountListPage }),
                          },
                          { path: 'counts/:id', lazy: page(() => import('./stock/CountEditorPage')) },
                        ],
                      },
                    ],
                  },
                  {
                    path: 'payments',
                    children: [
                      { index: true, lazy: page(() => import('./pages/AreaPlaceholderPage')) },
                      {
                        element: <RequirePermission anyOf={['treasury.view', 'treasury.cash_session']} />,
                        children: [{ path: 'cash', lazy: page(() => import('./payments/CashBoxesPage')) }],
                      },
                      {
                        element: <RequirePermission code="treasury.view" />,
                        children: [{ path: 'accounts', lazy: page(() => import('./payments/TreasuryAccountsPage')) }],
                      },
                      {
                        element: <RequirePermission code="reports.finance" />,
                        children: [
                          {
                            path: 'receivables',
                            lazy: async () => ({ Component: (await import('./payments/AgingPage')).ReceivablesPage }),
                          },
                          {
                            path: 'payables',
                            lazy: async () => ({ Component: (await import('./payments/AgingPage')).PayablesPage }),
                          },
                        ],
                      },
                      {
                        element: <RequirePermission code="payments.view" />,
                        children: [
                          { path: 'instruments', lazy: page(() => import('./payments/InstrumentsPage')) },
                          { path: 'statements', lazy: page(() => import('./payments/StatementPage')) },
                          // :kind = receipts (IN) | disbursements (OUT); :id = a number or "new"
                          { path: ':kind', lazy: page(() => import('./payments/PaymentListPage')) },
                          { path: ':kind/:id', lazy: page(() => import('./payments/PaymentEditorPage')) },
                        ],
                      },
                    ],
                  },
                  {
                    // Rapports (report 23): each screen with its own permission(s)
                    path: 'reports',
                    children: [
                      { index: true, lazy: page(() => import('./pages/AreaPlaceholderPage')) },
                      {
                        element: <RequirePermission code="reports.sales" />,
                        children: [{ path: 'sales', lazy: async () => ({ Component: (await import('./reports/ReportScreens')).SalesReportPage }) }],
                      },
                      {
                        element: <RequirePermission code="reports.margins" />,
                        children: [
                          {
                            element: <RequirePermission code="masterdata.cost.view" />,
                            children: [{ path: 'margins', lazy: async () => ({ Component: (await import('./reports/ReportScreens')).MarginsReportPage }) }],
                          },
                        ],
                      },
                      {
                        element: <RequirePermission code="purchases.view" />,
                        children: [{ path: 'purchases', lazy: async () => ({ Component: (await import('./reports/ReportScreens')).PurchasesReportPage }) }],
                      },
                      {
                        element: <RequirePermission code="reports.stock" />,
                        children: [{ path: 'stock-moves', lazy: async () => ({ Component: (await import('./reports/ReportScreens')).StockMovesReportPage }) }],
                      },
                      {
                        element: <RequirePermission code="reports.finance" />,
                        children: [{ path: 'cash-journal', lazy: page(() => import('./reports/CashJournalPage')) }],
                      },
                      {
                        element: <RequirePermission code="reports.accounting_export" />,
                        children: [{ path: 'accounting', lazy: page(() => import('./reports/AccountingExportPage')) }],
                      },
                    ],
                  },
                  // areas without a screen yet (a real screen gets its own route)
                  { path: ':area', lazy: page(() => import('./pages/AreaPlaceholderPage')) },
                ],
              },
            ],
          },
        ],
      },
      { path: '*', element: <Navigate to="/app" replace /> },
    ],
  },
])
