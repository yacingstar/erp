package dz.erp.backend.shared.totals;

import java.math.BigDecimal;

/**
 * How much of an invoice is still to be paid (BLUEPRINT Group 6, computed, never stored), the same rule for a sales
 * invoice and a supplier invoice:
 * <pre>
 * remaining = TTC - validated credit notes on it - allocations of counting payments
 * status    = PAID    when remaining <= 0
 *             PARTIAL when something is paid (allocations > 0) but remaining > 0
 *             UNPAID  otherwise (nothing paid; a credit note alone does not make it "partial")
 * </pre>
 * A "counting" payment is VALIDATED and not BOUNCED (a cancelled payment is not VALIDATED any more): when a cheque
 * bounces, its allocations stop counting and the invoice goes back to UNPAID / PARTIAL by itself.
 *
 * @param totalTtc    the invoice TTC
 * @param creditedTtc the TTC of its VALIDATED credit notes (0 if none)
 * @param paid        the allocations of counting payments to this invoice (0 if none)
 */
public record InvoiceSettlement(BigDecimal totalTtc, BigDecimal creditedTtc, BigDecimal paid) {

	public static final String UNPAID = "UNPAID";

	public static final String PARTIAL = "PARTIAL";

	public static final String PAID = "PAID";

	public InvoiceSettlement {
		creditedTtc = creditedTtc == null ? BigDecimal.ZERO : creditedTtc;
		paid = paid == null ? BigDecimal.ZERO : paid;
	}

	/** TTC - credit notes - payments; negative = paid too much (the customer / we have a credit). */
	public BigDecimal remaining() {
		return totalTtc.subtract(creditedTtc).subtract(paid);
	}

	public String status() {
		if (remaining().signum() <= 0) {
			return PAID;
		}
		return paid.signum() > 0 ? PARTIAL : UNPAID;
	}

}
