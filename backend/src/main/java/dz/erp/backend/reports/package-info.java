/**
 * Reports: the dashboard, the report screens (sales, margins, purchases, stock movements, cash journal) and the
 * accountant exports (Excel). READ-ONLY, and it owns NO table: every figure comes from the public read API of the module
 * that owns the data ({@code sales.SalesReports}, {@code purchases.PurchaseReports}, {@code stock.StockReports},
 * {@code payments.PaymentReports}), where the SQL lives (JdbcClient). This module only checks the permissions,
 * puts the pieces together, and writes the JSON pages and the .xlsx files (POI streaming writer). Nobody depends on
 * it, so it can never create a dependency cycle.
 */
@ApplicationModule(displayName = "Reports")
package dz.erp.backend.reports;

import org.springframework.modulith.ApplicationModule;
