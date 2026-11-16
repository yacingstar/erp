package dz.erp.backend.sales;

import java.math.BigDecimal;

/**
 * The part of a customer's balance that belongs to the PAYMENTS module: the opening balance and the payments
 * received. BLUEPRINT Group 6:
 * <pre>
 * customer balance = opening balance + validated invoices - validated credit notes
 *                    - validated, not bounced, not cancelled payments IN
 *                    + validated, not bounced, not cancelled refunds OUT to the customer (prompt 24)
 * </pre>
 * Sales computes its own part ({@link SalesReceivables}); the payments module implements this interface (a Spring
 * bean) for the rest.
 * <p>
 * Why an interface owned by sales, and not a call from sales to a payments class? The payments module will need
 * sales documents (a payment is allocated to a validated sales INVOICE, the "invoice remaining" uses its TTC and
 * credit notes), so payments depends on sales. If sales also called payments, the two modules would depend on each
 * other (a cycle, refused by Spring Modulith). With this interface the arrow stays one-way: payments → sales, exactly
 * like {@code stock.StockMoveSourceResolver} (purchases → stock).
 */
public interface CustomerPaymentParts {

	/**
	 * @param openingBalance the customer's opening balance (positive = the customer owed us at the start), 0 if none
	 * @param paymentsIn     sum of the customer's VALIDATED payments IN that are not bounced (a cancelled payment is
	 *                       not VALIDATED), 0 if none
	 * @param refundsOut     sum of the VALIDATED, not bounced refunds paid back to the customer (payments OUT)
	 */
	record Parts(BigDecimal openingBalance, BigDecimal paymentsIn, BigDecimal refundsOut) {
	}

	/** The parts of one customer of the CURRENT company. */
	Parts of(long customerId);

}
