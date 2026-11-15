package dz.erp.backend.sales.document;

import dz.erp.backend.platform.Permission;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.ApiException;

import org.springframework.http.HttpStatus;

/**
 * {@code @PreAuthorize} expressions of the sales endpoints, and the checks that depend on the document type (a credit
 * note needs sales.credit_note instead of sales.create / sales.validate) or on a rule inside a request (price,
 * credit limit, costs).
 */
final class SalesAccess {

	static final String VIEW = "hasAuthority('sales.view')";

	/** Drafts: sales.create (proformas, deliveries, invoices) or sales.credit_note (credit notes). */
	static final String EDIT = "hasAuthority('sales.create') or hasAuthority('sales.credit_note')";

	static final String CREATE = "hasAuthority('sales.create')";

	static final String VALIDATE = "hasAuthority('sales.validate') or hasAuthority('sales.credit_note')";

	static final String CANCEL = "hasAuthority('sales.cancel')";

	static final String COUNTER = "hasAuthority('sales.counter')";

	static final String VIEW_OR_COUNTER = "hasAuthority('sales.view') or hasAuthority('sales.counter')";

	static final String MARGIN = "hasAuthority('sales.view') and hasAuthority('masterdata.cost.view')";

	private SalesAccess() {
	}

	static void requireEdit(String docType) {
		require(SalesDocument.CREDIT_NOTE.equals(docType) ? Permission.SALES_CREDIT_NOTE : Permission.SALES_CREATE);
	}

	static void requireValidate(String docType) {
		require(SalesDocument.CREDIT_NOTE.equals(docType) ? Permission.SALES_CREDIT_NOTE : Permission.SALES_VALIDATE);
	}

	static boolean canSeeCost() {
		return has(Permission.COST_PRICE_VIEW);
	}

	static boolean canOverridePrice() {
		return has(Permission.SALES_PRICE_OVERRIDE);
	}

	static boolean canOverrideCredit() {
		return has(Permission.SALES_CREDIT_OVERRIDE);
	}

	private static void require(Permission permission) {
		if (!has(permission)) {
			throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
					"Vous n'avez pas la permission de faire cette action.");
		}
	}

	private static boolean has(Permission permission) {
		return CurrentUserContext.current().map(u -> u.hasPermission(permission.code())).orElse(false);
	}

}
