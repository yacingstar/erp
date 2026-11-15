package dz.erp.backend.sales;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;

/**
 * What the PAYMENTS module knows about the payment of sales invoices: the allocations of counting payments (VALIDATED,
 * not bounced) to each invoice. Sales uses it to show the paid status of its invoices ({@code UNPAID / PARTIAL /
 * PAID}, rule in {@code shared.totals.InvoiceSettlement}).
 * <p>
 * Same trick as {@link CustomerPaymentParts}: the interface belongs to sales and the payments module implements it,
 * so the dependency arrow stays payments → sales (payments needs the invoices; sales never calls payments' classes).
 */
public interface InvoicePayments {

	/**
	 * @return invoice id → sum of the allocations of counting payments; an invoice without any is absent (= 0)
	 */
	Map<Long, BigDecimal> paidAmounts(Collection<Long> invoiceIds);

}
