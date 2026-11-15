package dz.erp.backend.printing.internal;

import java.util.List;

import dz.erp.backend.printing.LegalMentions.Text;

/**
 * What {@code templates/print/receipt.html} sees (variable {@code v}): a payment receipt, ALREADY formatted. It has the
 * same accessors as {@link PrintView} for the shared fragments of layout.html (lbl, txt, watermark, company, doc,
 * party): lang, company, titleKey, draft, cancelled, number, date, dueDate, depot, references, party.
 *
 * @param amount       "12 500,00 DA" (with the currency word of the page language)
 * @param method       the payment method in both languages
 * @param instrument   cheque / traite rows, null otherwise
 * @param unallocated  "2 000,00" when part of the amount is an advance, else null
 */
public record ReceiptView(PrintView.Lang lang, PrintView.Company company, String titleKey, boolean draft,
		boolean cancelled, String number, String date, String dueDate, String depot, List<PrintView.Ref> references,
		PrintView.Party party, String partyKey, String amount, Text method, Instrument instrument, String account,
		List<Allocation> allocations, String allocatedTotal, String unallocated, String currency, Text wordsIntro,
		String wordsFr, String wordsAr, List<Text> mentions, String notes, String footerLeft, String pageLabel) {

	/** @param statusKey label key instr.IN_HAND, instr.DEPOSITED... */
	public record Instrument(String number, String bank, String dueDate, String drawer, String statusKey) {
	}

	/** @param kindKey label key: SALES_INVOICE / PURCHASE_INVOICE / openingBalance */
	public record Allocation(String kindKey, String number, String reference, String date, String amount) {
	}

}
