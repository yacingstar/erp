package dz.erp.backend.payments.payment;

import dz.erp.backend.platform.Permission;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.ApiException;

import org.springframework.http.HttpStatus;

/**
 * {@code @PreAuthorize} expressions of the payment endpoints, and the check that depends on the direction: money IN
 * (from a customer) needs payments.receive, money OUT (to a supplier) needs payments.pay. A cashier has receive but
 * not pay.
 */
final class PaymentAccess {

	static final String VIEW = "hasAuthority('payments.view')";

	/** Drafts, validation, allocations: receive or pay (the direction is checked inside, {@link #requireDirection}). */
	static final String WRITE = "hasAuthority('payments.receive') or hasAuthority('payments.pay')";

	static final String RECEIVE = "hasAuthority('payments.receive')";

	/** Cancel a payment, mark a cheque / traite as bounced. */
	static final String CANCEL = "hasAuthority('payments.cancel')";

	private PaymentAccess() {
	}

	static void requireDirection(String direction) {
		Permission needed = Payment.IN.equals(direction) ? Permission.PAYMENTS_RECEIVE : Permission.PAYMENTS_PAY;
		boolean ok = CurrentUserContext.current().map(u -> u.hasPermission(needed.code())).orElse(false);
		if (!ok) {
			throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
					"Vous n'avez pas la permission de faire cette action.");
		}
	}

}
