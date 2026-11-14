package dz.erp.backend.sales.document;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.printing.PrintDocument;
import dz.erp.backend.printing.PrintDocument.Kind;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * A sales document → the {@link PrintDocument} the printing module prints (in ONE read-only transaction; the PDF
 * itself is made after it, see {@link SalesPrintService}).
 * <ul>
 *   <li>the document is found like GET /documents/{id}: this company's, in a depot the user may use (else 404);</li>
 *   <li>the customer block comes from the document's snapshot columns, never from the customer master data;</li>
 *   <li>DRAFT = printed with the "BROUILLON" watermark and no number; VALIDATED = the official document; CANCELLED =
 *       not printable (409 NOT_PRINTABLE);</li>
 *   <li>due date on invoices and proformas; payment method when set; depot on delivery notes; references: proforma,
 *       delivery notes of an invoice, invoice of a credit note.</li>
 * </ul>
 */
@Component
@Transactional(readOnly = true)
class SalesPrintModel {

	private static final Map<String, Kind> KINDS = Map.of(SalesDocument.INVOICE, Kind.SALES_INVOICE,
			SalesDocument.DELIVERY, Kind.SALES_DELIVERY, SalesDocument.PROFORMA, Kind.SALES_PROFORMA,
			SalesDocument.CREDIT_NOTE, Kind.SALES_CREDIT_NOTE);

	private final SalesReadService read;

	private final CompanyDirectory companies;

	SalesPrintModel(SalesReadService read, CompanyDirectory companies) {
		this.read = read;
		this.companies = companies;
	}

	/**
	 * @param prices false = without prices and amounts (delivery notes only; ignored for the other documents)
	 * @param ticket the counter ticket: only for a counter-sale invoice (409 NOT_A_COUNTER_SALE otherwise)
	 */
	PrintDocument build(long id, boolean prices, boolean ticket) {
		SalesDocument doc = read.find(id);
		if (SalesDocument.CANCELLED.equals(doc.getStatus())) {
			throw Errors.conflict("NOT_PRINTABLE", "Un document annulé ne s'imprime pas.",
					Map.of("status", doc.getStatus()));
		}
		if (ticket && !(doc.is(SalesDocument.INVOICE) && doc.isCounterSale())) {
			throw Errors.conflict("NOT_A_COUNTER_SALE", "Le ticket de caisse est réservé aux ventes comptoir.",
					Map.of("docType", doc.getDocType()));
		}
		SalesDto.Detail d = read.detail(doc);
		Kind kind = KINDS.get(d.docType());
		boolean showPrices = !doc.is(SalesDocument.DELIVERY) || prices;

		SalesDto.Customer c = d.customer();
		PrintDocument.Party party = new PrintDocument.Party(c.name(), c.address(), c.wilaya(), c.rc(), c.nif(), c.nis(),
				c.ai(), c.taxRegime(), c.tvaExempt());

		List<PrintDocument.Reference> references = new ArrayList<>();
		if (d.sourceDocumentNumber() != null) {
			references.add(new PrintDocument.Reference(KINDS.get(d.sourceDocumentType()), d.sourceDocumentNumber()));
		}
		if (d.deliveries() != null) {
			d.deliveries().stream().filter(r -> r.number() != null)
				.forEach(r -> references.add(new PrintDocument.Reference(Kind.SALES_DELIVERY, r.number())));
		}

		List<PrintDocument.Line> lines = d.lines().stream()
			.map(l -> new PrintDocument.Line(l.lineNo(), l.productCode(), l.description(), l.lotNumber(), l.expiryDate(),
					l.quantity(), l.packagingName() != null ? l.packagingName() : l.baseUnitCode(), l.unitPriceHt(),
					l.discountPct(), l.taxRatePct(), l.lineTotalHt()))
			.toList();
		SalesDto.Totals t = d.totals();
		PrintDocument.Totals totals = new PrintDocument.Totals(t.subtotalHt(), t.globalDiscountPct(),
				t.globalDiscountAmount(), t.totalHt(),
				read.noTva(doc) ? List.of()
						: d.taxes().stream().map(x -> new PrintDocument.TaxLine(x.ratePct(), x.baseHt(), x.tva())).toList(),
				t.totalTva(), t.stampDuty(), t.totalTtc());

		boolean dueDate = doc.is(SalesDocument.INVOICE) || doc.is(SalesDocument.PROFORMA);
		String depotName = doc.is(SalesDocument.DELIVERY)
				? companies.depots(Set.of(doc.getDepotId())).get(doc.getDepotId()).name() : null;
		// a credit note names the invoice it corrects (legal mention, LegalMentions.CREDIT_NOTE_OF_INVOICE)
		String creditedInvoice = doc.is(SalesDocument.CREDIT_NOTE) ? d.sourceDocumentNumber() : null;
		return new PrintDocument(kind, doc.isDraft(), d.number(), d.docDate(), dueDate ? d.dueDate() : null,
				d.validatedAt(), d.currency(), party, List.copyOf(references), lines, showPrices, totals,
				showPrices ? d.paymentMethod() : null, read.companyTaxRegime(doc), depotName, creditedInvoice,
				d.notes());
	}

}
