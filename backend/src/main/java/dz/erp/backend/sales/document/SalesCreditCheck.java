package dz.erp.backend.sales.document;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.CustomerDirectory.CustomerInfo;
import dz.erp.backend.sales.CustomerPaymentParts;
import dz.erp.backend.sales.SalesReceivables;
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
 * Allowed anyway with sales.credit_override; the COMPTOIR customer is never limited.
 * <p>
 * Where the numbers come from (module boundaries): opening balance and payments from the payments module through
 * {@link CustomerPaymentParts}; invoices, credit notes and open deliveries from this module ({@link SalesReceivables}).
 * <p>
 * Two documents of the same customer validated at the same moment would both read the old exposure: a per-customer
 * advisory lock ({@link CompanyLocks}) makes the second wait until the first commits, then it reads the new numbers.
 */
@Component
class SalesCreditCheck {

	private final CustomerDirectory customers;

	private final SalesReceivables receivables;

	private final CustomerPaymentParts payments;

	private final CompanyLocks locks;

	SalesCreditCheck(CustomerDirectory customers, SalesReceivables receivables, CustomerPaymentParts payments,
			CompanyLocks locks) {
		this.customers = customers;
		this.receivables = receivables;
		this.payments = payments;
		this.locks = locks;
	}

	/** A delivery, or a direct invoice (it moves stock); never a proforma, an invoice from deliveries, a credit note. */
	static boolean applies(SalesDocument doc) {
		return doc.is(SalesDocument.DELIVERY) || (doc.is(SalesDocument.INVOICE) && doc.isMovesStock());
	}

	void check(SalesDocument doc) {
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
		SalesReceivables.Parts sales = receivables.customerParts(customer.id(), null);
		CustomerPaymentParts.Parts paid = payments.of(customer.id());
		BigDecimal balance = paid.openingBalance().add(sales.invoicedNet()).subtract(paid.paymentsIn());
		BigDecimal exposure = balance.add(sales.openDeliveries()).add(doc.getTotalTtc());
		if (exposure.compareTo(customer.creditLimit()) <= 0 || SalesAccess.canOverrideCredit()) {
			return;
		}
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("customerId", customer.id());
		details.put("balance", balance);
		details.put("openDeliveries", sales.openDeliveries());
		details.put("document", doc.getTotalTtc());
		details.put("exposure", exposure);
		details.put("creditLimit", customer.creditLimit());
		details.put("excess", exposure.subtract(customer.creditLimit()));
		throw new ApiException(HttpStatus.CONFLICT, "CREDIT_LIMIT_EXCEEDED",
				"Le plafond de crédit du client est dépassé.", details);
	}

}
