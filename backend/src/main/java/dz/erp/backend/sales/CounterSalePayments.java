package dz.erp.backend.sales;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Records the payment of a counter sale (BLUEPRINT pending item "Counter sale records its payment and cash movement in
 * the open cash session"). The sales module calls it INSIDE the counter-sale transaction, right after the invoice is
 * validated; the payments module implements it (a payment IN, validated, allocated to the invoice, + the treasury
 * movement). If it throws (e.g. 409 NO_OPEN_CASH_SESSION), the whole counter sale is rolled back: no invoice, no stock
 * move, no number used.
 * <p>
 * Why an interface owned by sales and not a domain event? Payments already depends on sales (allocations target sales
 * invoices), so sales may not call a payments class (cycle). An event published by sales would keep the arrow right,
 * but Spring Modulith's module listeners run AFTER the commit, in another transaction: a missing cash session could no
 * longer cancel the sale. A synchronous call through an interface keeps ONE transaction and says clearly, in the sales
 * code, that a counter sale needs a payment. Same pattern as {@link CustomerPaymentParts}.
 */
public interface CounterSalePayments {

	/**
	 * How the customer paid at the counter.
	 *
	 * @param method            CASH, CHEQUE, TRANSFER or CARD (TERM = not paid now: never given here)
	 * @param treasuryAccountId CARD / TRANSFER: the bank account the money goes to (null = the company's only active
	 *                          BANK / CCP account); CASH: ignored (the open cash session of the depot's cash box)
	 * @param instrumentNumber  CHEQUE: number (required), bank (required), due date and drawer (optional)
	 */
	record Paid(String method, Long treasuryAccountId, String instrumentNumber, String instrumentBank,
			LocalDate instrumentDueDate, String drawerName) {
	}

	/** The payment created: its id and legal number (RC-...). */
	record Recorded(long paymentId, String number) {
	}

	/**
	 * @param invoiceId  the counter-sale invoice, already VALIDATED in the current transaction
	 * @param customerId its customer (COMPTOIR or a chosen one)
	 * @param depotId    its depot: CASH goes to this depot's cash box
	 * @param date       the invoice date (= the payment date)
	 * @param amount     the invoice TTC (stamp duty included): the whole invoice is paid
	 */
	Recorded record(long invoiceId, long customerId, long depotId, LocalDate date, BigDecimal amount, Paid paid);

}
