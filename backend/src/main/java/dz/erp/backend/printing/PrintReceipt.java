package dz.erp.backend.printing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * What the payments module gives the printing module to print a payment (public API): « Reçu de paiement » for money
 * received (IN), « Bon de décaissement » for money paid (OUT). Same A4 layout as the other documents (company header,
 * page footer), with the allocations and the amount in words.
 *
 * @param in          true = received from a customer (Reçu de paiement), false = paid to a supplier
 * @param draft       printed with the "BROUILLON" watermark and without number
 * @param cancelled   printed with its number and the "ANNULÉ" watermark
 * @param party       the customer / supplier (current master data: a payment has no snapshot)
 * @param method      CASH, CHEQUE, TRAITE, TRANSFER or CARD
 * @param instrument  cheque / traite details, else null
 * @param accountName the treasury account (cash box, bank), may be null
 * @param unallocated the part of the amount not allocated (an advance), 0 if none
 */
public record PrintReceipt(boolean in, boolean draft, boolean cancelled, String number, LocalDate date,
		String currency, PrintDocument.Party party, String method, BigDecimal amount, Instrument instrument,
		String accountName, List<Allocation> allocations, BigDecimal unallocated, String notes) {

	/** @param status IN_HAND, DEPOSITED, CLEARED, BOUNCED */
	public record Instrument(String number, String bank, LocalDate dueDate, String drawerName, String status) {
	}

	/**
	 * One invoice (or the opening balance) this payment pays.
	 *
	 * @param openingBalance true = the partner's opening balance (no number)
	 * @param reference      a supplier invoice: the supplier's own number, else null
	 */
	public record Allocation(boolean openingBalance, String number, String reference, LocalDate date,
			BigDecimal amount) {
	}

}
