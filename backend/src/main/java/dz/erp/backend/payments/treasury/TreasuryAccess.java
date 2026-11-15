package dz.erp.backend.payments.treasury;

import dz.erp.backend.platform.Permission;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.ApiException;

import org.springframework.http.HttpStatus;

/** {@code @PreAuthorize} expressions of the treasury endpoints, and the checks that depend on the account. */
final class TreasuryAccess {

	static final String VIEW = "hasAuthority('treasury.view')";

	static final String EDIT = "hasAuthority('treasury.edit')";

	static final String CASH_SESSION = "hasAuthority('treasury.cash_session')";

	static final String VIEW_OR_CASH_SESSION = "hasAuthority('treasury.view') or hasAuthority('treasury.cash_session')";

	/** The counter screen's bank accounts (CARD / TRANSFER sale): sales.counter, no treasury permission needed. */
	static final String COUNTER_SALE = "hasAuthority('sales.counter')";

	/** Expenses / other movements: treasury.edit, or treasury.cash_session for a cash box (checked on the account). */
	static final String MOVEMENT = "hasAuthority('treasury.edit') or hasAuthority('treasury.cash_session')";

	private TreasuryAccess() {
	}

	/** A cashier (treasury.cash_session only) may record expenses / other movements on a CASH account only. */
	static void requireMovementOn(TreasuryAccount account) {
		if (has(Permission.TREASURY_EDIT) || (account.isCash() && has(Permission.CASH_SESSION_MANAGE))) {
			return;
		}
		throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Vous n'avez pas la permission de faire cette action.");
	}

	private static boolean has(Permission permission) {
		return CurrentUserContext.current().map(u -> u.hasPermission(permission.code())).orElse(false);
	}

}
