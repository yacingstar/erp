package dz.erp.backend.stock.common;

import dz.erp.backend.platform.Permission;
import dz.erp.backend.shared.security.CurrentUserContext;

/**
 * {@code @PreAuthorize} expressions of the stock endpoints, and "may this user see costs?".
 * <ul>
 *   <li>{@link #VIEW}: stock levels, stock card, FEFO, transfer and count lists;</li>
 *   <li>{@link #TRANSFER}: create / change / validate / cancel transfers;</li>
 *   <li>{@link #COUNT}: create / change / validate inventory counts (an INITIAL count also needs
 *       masterdata.cost.view: the user types costs);</li>
 *   <li>{@link #VALUATION}: stock value (quantity x CMUP) needs masterdata.cost.view too;</li>
 *   <li>{@link #canSeeCost()}: unit costs / CMUP appear in answers only with masterdata.cost.view.</li>
 * </ul>
 */
public final class StockAccess {

	public static final String VIEW = "hasAuthority('stock.view')";

	public static final String TRANSFER = "hasAuthority('stock.transfer')";

	public static final String COUNT = "hasAuthority('stock.count')";

	public static final String VALUATION = "hasAuthority('stock.view') and hasAuthority('masterdata.cost.view')";

	private StockAccess() {
	}

	public static boolean canSeeCost() {
		return CurrentUserContext.current()
			.map(user -> user.hasPermission(Permission.COST_PRICE_VIEW.code()))
			.orElse(false);
	}

}
