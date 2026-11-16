package dz.erp.backend.reports;

import dz.erp.backend.platform.Permission;
import dz.erp.backend.shared.security.CurrentUserContext;

/**
 * Who may see what (report 23). {@code @PreAuthorize} expressions of the report endpoints, and the checks of the
 * dashboard tiles (each tile only with its permission).
 * <pre>
 * sales report                 reports.sales
 * margin report                reports.margins AND masterdata.cost.view (margins are made of cost prices)
 * purchase report              purchases.view: it only adds up the documents the user can already open (same depots),
 *                              so it shows nothing new; a storekeeper who handles the purchases may use it
 * stock movements report       reports.stock; the values (quantity x cost) only with masterdata.cost.view
 * cash journal                 reports.finance
 * accountant exports           reports.accounting_export
 * </pre>
 */
final class ReportsAccess {

	static final String SALES = "hasAuthority('reports.sales')";

	static final String MARGINS = "hasAuthority('reports.margins') and hasAuthority('masterdata.cost.view')";

	static final String PURCHASES = "hasAuthority('purchases.view')";

	static final String STOCK = "hasAuthority('reports.stock')";

	static final String FINANCE = "hasAuthority('reports.finance')";

	static final String ACCOUNTING = "hasAuthority('reports.accounting_export')";

	private ReportsAccess() {
	}

	static boolean has(Permission permission) {
		return CurrentUserContext.current().map(u -> u.hasPermission(permission.code())).orElse(false);
	}

	static boolean canSeeCost() {
		return has(Permission.COST_PRICE_VIEW);
	}

}
