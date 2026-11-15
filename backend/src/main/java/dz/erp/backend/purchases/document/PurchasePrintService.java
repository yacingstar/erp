package dz.erp.backend.purchases.document;

import java.util.List;
import java.util.Map;
import java.util.Set;

import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.printing.DocumentPrinter;
import dz.erp.backend.printing.PrintDocument;
import dz.erp.backend.printing.PrintDocument.Kind;
import dz.erp.backend.printing.PrintLanguage;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * PDF of a purchase ORDER (bon de commande, sent to the supplier). The order is read like GET /documents/{id} (this
 * company's, a depot of the user, else 404) in one read-only transaction; the PDF is made after it. The supplier
 * block comes from the order's snapshot columns. DRAFT = "BROUILLON" watermark and no number; CANCELLED = its number
 * and an "ANNULÉ / ملغى" watermark; receptions, invoices and credit notes: 409 NOT_PRINTABLE.
 */
@Service
public class PurchasePrintService {

	private final PurchaseReadService read;

	private final CompanyDirectory companies;

	private final DocumentPrinter printer;

	private final TransactionTemplate readOnly;

	PurchasePrintService(PurchaseReadService read, CompanyDirectory companies, DocumentPrinter printer,
			PlatformTransactionManager transactions) {
		this.read = read;
		this.companies = companies;
		this.printer = printer;
		this.readOnly = new TransactionTemplate(transactions);
		this.readOnly.setReadOnly(true);
	}

	/** @param prices false = without prices and amounts */
	public PrintDocument document(long id, boolean prices) {
		return readOnly.execute(status -> build(id, prices));
	}

	public byte[] pdf(PrintDocument doc, PrintLanguage language) {
		return printer.a4(doc, language);
	}

	private PrintDocument build(long id, boolean prices) {
		PurchaseDto.Detail d = read.get(id);
		if (!PurchaseDocument.ORDER.equals(d.docType())) {
			throw Errors.conflict("NOT_PRINTABLE", "Seul un bon de commande s'imprime.",
					Map.of("docType", d.docType(), "status", d.status()));
		}
		PurchaseDto.Supplier s = d.supplier();
		PrintDocument.Party party = new PrintDocument.Party(s.name(), s.address(), s.wilaya(), s.rc(), s.nif(), s.nis(),
				s.ai(), null, false);
		List<PrintDocument.Line> lines = d.lines().stream()
			.map(l -> new PrintDocument.Line(l.lineNo(), l.productCode(), l.description(), l.descriptionAr(),
					l.lotNumber(), l.expiryDate(),
					l.quantity(), l.packagingName() != null ? l.packagingName() : l.baseUnitCode(), l.unitPriceHt(),
					l.discountPct(), l.taxRatePct(), l.lineTotalHt()))
			.toList();
		PurchaseDto.Totals t = d.totals();
		PrintDocument.Totals totals = new PrintDocument.Totals(t.subtotalHt(), t.globalDiscountPct(),
				t.globalDiscountAmount(), t.totalHt(),
				d.taxes().stream().map(x -> new PrintDocument.TaxLine(x.ratePct(), x.baseHt(), x.tva())).toList(),
				t.totalTva(), t.stampDuty(), t.totalTtc());
		String depot = companies.depots(Set.of(d.depotId())).get(d.depotId()).name();
		return new PrintDocument(Kind.PURCHASE_ORDER, "DRAFT".equals(d.status()),
				PurchaseDocument.CANCELLED.equals(d.status()), d.number(), d.docDate(), null,
				d.validatedAt(), d.currency(), party, List.of(), lines, prices, totals,
				prices ? d.paymentMethod() : null, d.companyTaxRegime(), depot, null, d.notes());
	}

}
