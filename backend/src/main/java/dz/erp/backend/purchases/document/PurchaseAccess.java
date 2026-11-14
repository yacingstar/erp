package dz.erp.backend.purchases.document;

import dz.erp.backend.platform.Permission;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.ApiException;

import org.springframework.http.HttpStatus;

/**
 * {@code @PreAuthorize} expressions of the purchase endpoints, and the checks that depend on the document type
 * (a credit note needs purchases.credit_note instead of purchases.create / purchases.validate).
 */
final class PurchaseAccess {

	static final String VIEW = "hasAuthority('purchases.view')";

	/** Drafts: purchases.create (orders, receptions, invoices) or purchases.credit_note (credit notes). */
	static final String EDIT = "hasAuthority('purchases.create') or hasAuthority('purchases.credit_note')";

	static final String VALIDATE = "hasAuthority('purchases.validate') or hasAuthority('purchases.credit_note')";

	static final String CANCEL = "hasAuthority('purchases.cancel')";

	static final String LANDED_COSTS = "hasAuthority('purchases.create')";

	private PurchaseAccess() {
	}

	static void requireEdit(String docType) {
		require(PurchaseDocument.CREDIT_NOTE.equals(docType) ? Permission.PURCHASES_CREDIT_NOTE
				: Permission.PURCHASES_CREATE);
	}

	static void requireValidate(String docType) {
		require(PurchaseDocument.CREDIT_NOTE.equals(docType) ? Permission.PURCHASES_CREDIT_NOTE
				: Permission.PURCHASES_VALIDATE);
	}

	static boolean canSeeCost() {
		return has(Permission.COST_PRICE_VIEW);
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
