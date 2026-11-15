package dz.erp.backend.printing;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * What a module gives the printing module to print one document (public API). Everything comes from the DOCUMENT
 * itself: the partner block from the snapshot columns (customer_* / supplier_*), never from the live master data;
 * our company's header is added by {@link DocumentPrinter}.
 *
 * @param draft            true = printed with a big "BROUILLON / مسودة" watermark and without number
 * @param cancelled        true = a cancelled document: printed with its number and a big "ANNULÉ / ملغى" watermark
 * @param number           the legal number (null on a draft)
 * @param dueDate          printed when not null (the caller decides which documents show one)
 * @param validatedAt      time of validation (the counter ticket prints it), may be null
 * @param references       other documents this one refers to (proforma of a BL, BLs of an invoice, invoice of a
 *                         credit note...)
 * @param showPrices       false = no price, no amount and no total column (a delivery note printed for the driver)
 * @param paymentMethod    CASH, CHEQUE, TRANSFER, CARD, TERM or null
 * @param companyTaxRegime OUR regime for this document: NORMAL / IFU (the validation snapshot; for a draft the current
 *                         one); null = the company's current regime
 * @param depotName        the depot (printed on delivery notes and orders), may be null
 * @param creditedInvoice  a credit note: the number of the invoice it corrects (legal mention "Avoir sur la facture
 *                         N° ..."), else null
 */
public record PrintDocument(Kind kind, boolean draft, boolean cancelled, String number, LocalDate docDate, LocalDate dueDate,
		Instant validatedAt, String currency, Party party, List<Reference> references, List<Line> lines,
		boolean showPrices, Totals totals, String paymentMethod, String companyTaxRegime, String depotName,
		String creditedInvoice, String notes) {

	public enum Kind {

		SALES_INVOICE(true), SALES_DELIVERY(true), SALES_PROFORMA(true), SALES_CREDIT_NOTE(true),
		PURCHASE_ORDER(false);

		private final boolean sales;

		Kind(boolean sales) {
			this.sales = sales;
		}

		/** A document WE issue to a customer (our legal mentions apply). */
		public boolean isSales() {
			return sales;
		}

	}

	/**
	 * The customer or the supplier, as copied on the document.
	 *
	 * @param taxRegime NORMAL / IFU (customers only, null for a supplier)
	 * @param tvaExempt the customer is TVA-exempt (false for a supplier)
	 */
	public record Party(String name, String address, String wilaya, String rc, String nif, String nis, String ai,
			String taxRegime, boolean tvaExempt) {
	}

	/** Another document: "Proforma N° PF-2026-000001". */
	public record Reference(Kind kind, String number) {
	}

	/**
	 * @param description   the French designation (snapshot of the line)
	 * @param descriptionAr the Arabic designation (snapshot), may be null: Arabic pages then print the French one
	 * @param unit        the packaging name, or the base unit code
	 * @param lotNumber   may be null; {@code expiryDate} too
	 * @param unitPriceHt in the line's unit (packaging); ignored when prices are not shown
	 */
	public record Line(int lineNo, String productCode, String description, String descriptionAr, String lotNumber, LocalDate expiryDate,
			BigDecimal quantity, String unit, BigDecimal unitPriceHt, BigDecimal discountPct, BigDecimal taxRatePct,
			BigDecimal lineTotalHt) {
	}

	/** @param taxes TVA per rate; EMPTY when the document charges no TVA (then no TVA column nor breakdown) */
	public record Totals(BigDecimal subtotalHt, BigDecimal globalDiscountPct, BigDecimal globalDiscountAmount,
			BigDecimal totalHt, List<TaxLine> taxes, BigDecimal totalTva, BigDecimal stampDuty, BigDecimal totalTtc) {
	}

	public record TaxLine(BigDecimal ratePct, BigDecimal baseHt, BigDecimal tva) {
	}

}
