package dz.erp.backend.masterdata.common;

import dz.erp.backend.platform.Permission;
import dz.erp.backend.shared.security.CurrentUserContext;

/**
 * Who may do what in master data. The constants are Spring Security expressions for {@code @PreAuthorize}
 * (annotations need compile-time constants, so the codes are written out; {@code PermissionExpressionsTests}
 * checks they are real codes of {@link Permission}).
 * <ul>
 *   <li>{@link #VIEW}: read everything (except cost prices);</li>
 *   <li>{@link #EDIT}: create / change / archive products, families, units, TVA rates, price levels, customers,
 *       suppliers, and import them;</li>
 *   <li>{@link #PRICES_EDIT}: change selling prices;</li>
 *   <li>{@link #canSeeCostPrice()}: cost_price (CMUP) is in the responses only with masterdata.cost.view.</li>
 * </ul>
 */
public final class MasterDataAccess {

	public static final String VIEW = "hasAuthority('masterdata.view')";

	public static final String EDIT = "hasAuthority('masterdata.edit')";

	public static final String PRICES_EDIT = "hasAuthority('masterdata.prices.edit')";

	private MasterDataAccess() {
	}

	public static boolean canSeeCostPrice() {
		return has(Permission.COST_PRICE_VIEW);
	}

	public static boolean canEditPrices() {
		return has(Permission.PRICES_EDIT);
	}

	private static boolean has(Permission permission) {
		return CurrentUserContext.current().map(user -> user.hasPermission(permission.code())).orElse(false);
	}

}
