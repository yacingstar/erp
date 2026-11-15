package dz.erp.backend.printing.internal;

import java.util.List;

/**
 * What {@code templates/print/statement.html} sees (variable {@code v}): a customer / supplier statement, ALREADY
 * formatted, with the accessors the shared fragments of layout.html need (see {@link ReceiptView}).
 *
 * @param period "01/01/2026 – 31/03/2026" (an open side is printed as "…")
 */
public record StatementView(PrintView.Lang lang, PrintView.Company company, String titleKey, boolean draft,
		boolean cancelled, String number, String date, String dueDate, String depot, List<PrintView.Ref> references,
		PrintView.Party party, String partnerCode, String period, String openingBalance, List<Line> lines,
		String totalDebit, String totalCredit, String closingBalance, String currency, String footerLeft,
		String pageLabel) {

	/** @param kindKey label key of the line kind (stmt.INVOICE...); debit / credit "" when 0 */
	public record Line(String date, String kindKey, String number, String reference, String debit, String credit,
			String balance) {
	}

}
