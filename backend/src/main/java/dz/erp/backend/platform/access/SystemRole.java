package dz.erp.backend.platform.access;

import static dz.erp.backend.platform.Permission.*;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

import dz.erp.backend.platform.Permission;

/**
 * The ready-made roles created for every new tenant (role.is_system = true). The owner can later create custom
 * roles; these are only sensible defaults.
 * <p>
 * Cost prices ({@link Permission#COST_PRICE_VIEW}, and the margin report that uses them) are for the owner and the
 * manager only: cashiers, salespeople and warehouse keepers never see them by default.
 */
public enum SystemRole {

	/** Everything. */
	OWNER("Propriétaire", EnumSet.allOf(Permission.class)),

	/** Runs the business day to day: everything except managing users and company settings. */
	MANAGER("Gérant", except(USERS_MANAGE, SETTINGS_EDIT)),

	/** Counter sales and cash collection; no cost prices, no document validation outside the counter. */
	CASHIER("Caissier", EnumSet.of(
			MASTERDATA_VIEW,
			SALES_VIEW, COUNTER_SALE,
			STOCK_VIEW,
			PAYMENTS_VIEW, PAYMENTS_RECEIVE, CASH_SESSION_MANAGE)),

	/** Warehouse keeper: stock movements and goods receipts (as drafts); no cost prices, no stock adjustment. */
	WAREHOUSE_KEEPER("Magasinier", EnumSet.of(
			MASTERDATA_VIEW,
			STOCK_VIEW, STOCK_TRANSFER, STOCK_COUNT,
			PURCHASES_VIEW, PURCHASES_CREATE,
			SALES_VIEW)),

	/** Salesperson: prepares sales documents (drafts) and collects payments; no cost prices. */
	SALESPERSON("Commercial", EnumSet.of(
			MASTERDATA_VIEW,
			SALES_VIEW, SALES_CREATE,
			STOCK_VIEW,
			PAYMENTS_VIEW, PAYMENTS_RECEIVE,
			REPORTS_SALES));

	private final String displayName;

	private final Set<Permission> permissions;

	SystemRole(String displayName, Set<Permission> permissions) {
		this.displayName = displayName;
		this.permissions = Set.copyOf(permissions);
	}

	/** The role name stored in role.name (French, as shown to users). */
	public String displayName() {
		return displayName;
	}

	public Set<Permission> permissions() {
		return permissions;
	}

	private static Set<Permission> except(Permission... excluded) {
		EnumSet<Permission> all = EnumSet.allOf(Permission.class);
		Arrays.asList(excluded).forEach(all::remove);
		return all;
	}

}
