package dz.erp.backend.payments.statement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** JSON shapes of the statements (relevés) and of the debt aging (balance âgée). */
public final class StatementDto {

	private StatementDto() {
	}

	/**
	 * A customer / supplier statement. {@code balance} values are "what is owed" (the customer owes us / we owe the
	 * supplier) when positive. Debit / credit in the accounting sense of the partner's account: customer = invoices in
	 * debit, payments in credit; supplier = invoices in credit, payments in debit.
	 *
	 * @param from           null = from the beginning
	 * @param to             null = up to now (then closingBalance = the partner's current balance)
	 * @param openingBalance everything dated before {@code from} (0 without {@code from})
	 */
	public record Statement(String partnerType, long partnerId, String partnerCode, String partnerName,
			LocalDate from, LocalDate to, String currency, BigDecimal openingBalance, List<Line> lines,
			BigDecimal totalDebit, BigDecimal totalCredit, BigDecimal closingBalance) {
	}

	/**
	 * @param kind       OPENING_BALANCE, INVOICE, CREDIT_NOTE, PAYMENT, BOUNCE (cheque / traite bounced: the payment
	 *                   stops counting), CANCELLATION (payment cancelled)
	 * @param documentId the invoice / credit note / payment / opening balance id
	 * @param reference  credit note: the invoice it corrects; supplier invoice: the supplier's number; payment: the
	 *                   cheque / traite number; bounce / cancellation: the reason
	 * @param amount     the signed effect on the balance (+ raises what is owed)
	 * @param balance    running balance after this line
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Line(LocalDate date, String kind, long documentId, String number, String reference, String method,
			BigDecimal debit, BigDecimal credit, BigDecimal amount, BigDecimal balance) {
	}

	/**
	 * Debt aging: per partner, what remains to pay of each invoice (after credit notes and allocations of counting
	 * payments), by days past its due date at {@code asOf}; the opening balance counts with its balance date as due
	 * date. {@code credits} = advances (unallocated payments) + amounts paid / credited above an invoice: they lower
	 * the balance but belong to no bucket.
	 */
	public record Aging(String partnerType, LocalDate asOf, List<AgingRow> rows, AgingRow totals) {
	}

	/**
	 * @param notDue  due date after asOf
	 * @param days0to30 0 to 30 days past due (0 = due today), and so on; over90 = more than 90 days
	 * @param totalDue sum of the buckets
	 * @param balance  totalDue - credits (= the partner's balance)
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record AgingRow(Long partnerId, String partnerCode, String partnerName, BigDecimal notDue,
			BigDecimal days0to30, BigDecimal days31to60, BigDecimal days61to90, BigDecimal over90, BigDecimal totalDue,
			BigDecimal credits, BigDecimal balance) {
	}

}
