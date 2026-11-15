package dz.erp.backend.purchases;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;

/**
 * What the PAYMENTS module knows about the payment of supplier invoices: the allocations of counting payments OUT
 * (VALIDATED, not bounced) to each invoice. Purchases uses it to show the paid status of its invoices (UNPAID /
 * PARTIAL / PAID, rule in {@code shared.totals.InvoiceSettlement}).
 * <p>
 * The interface belongs to purchases and the payments module implements it, so the dependency arrow stays
 * payments → purchases (same pattern as {@code sales.InvoicePayments}).
 */
public interface SupplierInvoicePayments {

	/** @return invoice id → sum of the allocations of counting payments; an invoice without any is absent (= 0) */
	Map<Long, BigDecimal> paidAmounts(Collection<Long> invoiceIds);

}
