package dz.erp.backend.sales.document;

import dz.erp.backend.printing.DocumentPrinter;
import dz.erp.backend.printing.PdfResponse;
import dz.erp.backend.printing.PrintDocument;
import dz.erp.backend.printing.PrintLanguage;

import org.springframework.stereotype.Service;

/**
 * PDF of a sales document: A4 (invoice, delivery note, proforma, credit note) or the 80 mm counter ticket.
 * Not {@code @Transactional}: the document is read in {@link SalesPrintModel}'s own read-only transaction, then the
 * PDF is made without holding a database connection.
 */
@Service
public class SalesPrintService {

	/** The PDF and the name to give the file ("FA-2026-000012.pdf", "brouillon-42.pdf"). */
	public record Pdf(byte[] content, String fileName) {
	}

	private final SalesPrintModel model;

	private final DocumentPrinter printer;

	SalesPrintService(SalesPrintModel model, DocumentPrinter printer) {
		this.model = model;
		this.printer = printer;
	}

	public Pdf pdf(long id, PrintLanguage language, boolean prices) {
		PrintDocument doc = model.build(id, prices, false);
		return new Pdf(printer.a4(doc, language), PdfResponse.fileName(doc, id));
	}

	public Pdf ticket(long id, PrintLanguage language) {
		PrintDocument doc = model.build(id, true, true);
		return new Pdf(printer.ticket(doc, language), PdfResponse.fileName(doc, id));
	}

}
