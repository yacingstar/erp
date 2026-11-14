package dz.erp.backend.platform;

/**
 * The legal numbering series (document_sequence.doc_type) and their prefix code. Public API of the platform module:
 * every module that validates a document asks {@link DocumentNumbering} for its number with one of these.
 * <p>
 * {@link #name()} is stored in document_sequence.doc_type, so the names must NEVER change once released. The
 * default prefix of a year is {@code <prefixCode>-<year>-}, e.g. {@code FA-2026-} → number {@code FA-2026-00001}.
 */
public enum DocumentType {

	SALES_PROFORMA("PF"),
	SALES_DELIVERY("BL"),
	SALES_INVOICE("FA"),
	SALES_CREDIT_NOTE("AV"),
	PURCHASE_ORDER("BC"),
	PURCHASE_RECEIPT("BR"),
	PURCHASE_INVOICE("FF"),
	PURCHASE_CREDIT_NOTE("AF"),
	STOCK_TRANSFER("TR"),
	INVENTORY_COUNT("INV"),
	PAYMENT_IN("RC"),
	PAYMENT_OUT("DC");

	private final String prefixCode;

	DocumentType(String prefixCode) {
		this.prefixCode = prefixCode;
	}

	/** "FA", "BR"... */
	public String prefixCode() {
		return prefixCode;
	}

	/** The prefix of a new company-wide series: {@code FA-2026-} (same pattern as the onboarding CLI). */
	public String defaultPrefix(int year) {
		return prefixCode + "-" + year + "-";
	}

}
