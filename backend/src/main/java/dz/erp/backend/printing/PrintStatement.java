package dz.erp.backend.printing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * A customer / supplier statement (relevé de compte) to print (public API): the opening line, every movement of the
 * period with its running balance, the totals and the closing balance. Debit / credit are in the accounting sense of
 * the partner's account: customer = invoices in debit, payments in credit; supplier = invoices in credit, payments in
 * debit. {@code balance} is always "what is owed" (the customer owes us / we owe the supplier) when positive.
 *
 * @param from / to the period (null = from the beginning / up to today)
 */
public record PrintStatement(boolean customer, PrintDocument.Party party, String partnerCode, LocalDate from,
		LocalDate to, LocalDate printedOn, String currency, BigDecimal openingBalance, List<Line> lines,
		BigDecimal totalDebit, BigDecimal totalCredit, BigDecimal closingBalance) {

	/**
	 * @param kind      OPENING_BALANCE, INVOICE, CREDIT_NOTE, PAYMENT, BOUNCE, CANCELLATION
	 * @param reference free text (cheque number, invoice corrected by a credit note, supplier's invoice number...)
	 * @param debit     0 when the line is a credit (and the other way round)
	 */
	public record Line(LocalDate date, String kind, String number, String reference, BigDecimal debit,
			BigDecimal credit, BigDecimal balance) {
	}

}
