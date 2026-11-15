package dz.erp.backend.sales.document;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.CustomerDirectory.CustomerInfo;
import dz.erp.backend.shared.persistence.CompanyLocks;
import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Credit limit check, at validation of a DELIVERY or a DIRECT invoice (after the totals are computed) - the
 * documents that let goods leave. An invoice made FROM deliveries is not checked: its goods are already out (they
 * were checked with their deliveries), refusing the invoice would not lower the risk.
 * <pre>
 * balance       = opening balance + validated invoices - validated credit notes - validated, not bounced payments IN
 * exposure      = balance + validated deliveries not on a validated invoice yet (their TTC) + this document's TTC
 * refused when  credit_limit is not null AND exposure > credit_limit   (409 CREDIT_LIMIT_EXCEEDED)
 * </pre>
 * With sales.credit_override the user may go over the limit, but only after an explicit confirmation: without
 * {@code acceptCreditLimitOverride} the answer is 409 CREDIT_LIMIT_CONFIRMATION_REQUIRED (same details); the screen
 * shows the numbers and sends the request again with the flag. The COMPTOIR customer is never limited.
 * <p>
 * The numbers come from {@link SalesExposure} (also GET /customers/{id}/exposure): opening balance and payments from
 * the payments module, invoices, credit notes and open deliveries from this module.
 * <p>
 * Two documents of the same customer validated at the same moment would both read the old exposure: a per-customer
 * advisory lock ({@link CompanyLocks}) makes the second wait until the first commits, then it reads the new numbers.
 */
@Component
class SalesCreditCheck {

	private final CustomerDirectory customers;

	private final SalesExposure exposures;

	private final CompanyLocks locks;

	SalesCreditCheck(CustomerDirectory customers, SalesExposure exposures, CompanyLocks locks) {
		this.customers = customers;
		this.exposures = exposures;
		this.locks = locks;
	}

	/**
	 * A delivery, or a direct invoice (it moves stock); never a proforma, an invoice from deliveries, a credit note.
	 * A counter sale only when it is sold "à terme" (TERM): paid at once (cash, cheque, card, transfer), it creates no
	 * new debt (prompt 21).
	 */
	static boolean applies(SalesDocument doc) {
		if (doc.isCounterSale() && !TERM.equals(doc.getPaymentMethod())) {
			return false;
		}
		return doc.is(SalesDocument.DELIVERY) || (doc.is(SalesDocument.INVOICE) && doc.isMovesStock());
	}

	private static final String TERM = "TERM";

	/** @param acceptOverride the user saw CREDIT_LIMIT_CONFIRMATION_REQUIRED and confirms (needs sales.credit_override) */
	void check(SalesDocument doc, boolean acceptOverride) {
		if (!applies(doc)) {
			return;
		}
		CustomerInfo customer = customers.customer(doc.getCustomerId())
			.orElseThrow(() -> Errors.invalidReference("customerId", doc.getCustomerId()));
		if (customer.isCounterCustomer() || customer.creditLimit() == null) {
			return;
		}
		locks.lock("sales_credit_" + customer.id(), doc.getCompanyId());
		// a direct invoice has no deliveries of its own: nothing is left out of the open deliveries
		SalesExposure.Position position = exposures.position(customer.id());
		BigDecimal balance = position.balance();
		BigDecimal exposure = balance.add(position.openDeliveries()).add(doc.getTotalTtc());
		boolean override = SalesAccess.canOverrideCredit();
		if (exposure.compareTo(customer.creditLimit()) <= 0 || (override && acceptOverride)) {
			return;
		}
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("customerId", customer.id());
		details.put("balance", balance);
		details.put("openDeliveries", position.openDeliveries());
		details.put("document", doc.getTotalTtc());
		details.put("exposure", exposure);
		details.put("creditLimit", customer.creditLimit());
		details.put("excess", exposure.subtract(customer.creditLimit()));
		if (override) {
			throw new ApiException(HttpStatus.CONFLICT, "CREDIT_LIMIT_CONFIRMATION_REQUIRED",
					"Le plafond de crédit du client est dépassé : confirmez pour valider quand même.", details);
		}
		throw new ApiException(HttpStatus.CONFLICT, "CREDIT_LIMIT_EXCEEDED",
				"Le plafond de crédit du client est dépassé.", details);
	}

}
