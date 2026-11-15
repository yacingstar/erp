package dz.erp.backend.payments.statement;

import java.time.LocalDate;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.SupplierDirectory;
import dz.erp.backend.printing.DocumentPrinter;
import dz.erp.backend.printing.PdfResponse;
import dz.erp.backend.printing.PrintDocument;
import dz.erp.backend.printing.PrintLanguage;
import dz.erp.backend.printing.PrintStatement;
import dz.erp.backend.shared.time.AlgeriaTime;
import dz.erp.backend.shared.web.Errors;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * <pre>
 * GET /api/payments/statements/customers/{id}?from=&to=                 relevé client (JSON)         payments.view
 * GET /api/payments/statements/customers/{id}/pdf?from=&to=&lang=       relevé client (PDF)          payments.view
 * GET /api/payments/statements/suppliers/{id}?from=&to=                 relevé fournisseur           payments.view
 * GET /api/payments/statements/suppliers/{id}/pdf?from=&to=&lang=                                    payments.view
 * GET /api/payments/aging/customers?asOf=          balance âgée clients (default today)          reports.finance
 * GET /api/payments/aging/suppliers?asOf=          balance âgée fournisseurs                      reports.finance
 * </pre>
 * {@code from} / {@code to} optional (both included); {@code to} before {@code from} = 400.
 */
@RestController
@RequestMapping("/api/payments")
class StatementController {

	static final String VIEW = "hasAuthority('payments.view')";

	static final String FINANCE = "hasAuthority('reports.finance')";

	private final Statements statements;

	private final Aging aging;

	private final PdfModel pdfModel;

	private final DocumentPrinter printer;

	StatementController(Statements statements, Aging aging, PdfModel pdfModel, DocumentPrinter printer) {
		this.statements = statements;
		this.aging = aging;
		this.pdfModel = pdfModel;
		this.printer = printer;
	}

	@GetMapping("/statements/customers/{id}")
	@PreAuthorize(VIEW)
	StatementDto.Statement customer(@PathVariable long id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		checkRange(from, to);
		return statements.customer(id, from, to);
	}

	@GetMapping("/statements/suppliers/{id}")
	@PreAuthorize(VIEW)
	StatementDto.Statement supplier(@PathVariable long id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		checkRange(from, to);
		return statements.supplier(id, from, to);
	}

	@GetMapping("/statements/customers/{id}/pdf")
	@PreAuthorize(VIEW)
	ResponseEntity<byte[]> customerPdf(@PathVariable long id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) String lang) {
		checkRange(from, to);
		PrintLanguage language = PrintLanguage.fromParam(lang);
		PrintStatement model = pdfModel.customer(id, from, to);
		return PdfResponse.inline(printer.statement(model, language), "releve-" + model.partnerCode() + ".pdf");
	}

	@GetMapping("/statements/suppliers/{id}/pdf")
	@PreAuthorize(VIEW)
	ResponseEntity<byte[]> supplierPdf(@PathVariable long id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) String lang) {
		checkRange(from, to);
		PrintLanguage language = PrintLanguage.fromParam(lang);
		PrintStatement model = pdfModel.supplier(id, from, to);
		return PdfResponse.inline(printer.statement(model, language), "releve-" + model.partnerCode() + ".pdf");
	}

	@GetMapping("/aging/customers")
	@PreAuthorize(FINANCE)
	StatementDto.Aging agingCustomers(
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
		return aging.customers(asOf == null ? AlgeriaTime.today() : asOf);
	}

	@GetMapping("/aging/suppliers")
	@PreAuthorize(FINANCE)
	StatementDto.Aging agingSuppliers(
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
		return aging.suppliers(asOf == null ? AlgeriaTime.today() : asOf);
	}

	private static void checkRange(LocalDate from, LocalDate to) {
		if (from != null && to != null && to.isBefore(from)) {
			throw Errors.validation("to", "doit être après from");
		}
	}

	/**
	 * The statement → the printing model, in ONE read-only transaction (the PDF is made after it, without holding a
	 * database connection). The partner block is the current customer / supplier.
	 */
	@Component
	@Transactional(readOnly = true)
	static class PdfModel {

		private final Statements statements;

		private final CustomerDirectory customers;

		private final SupplierDirectory suppliers;

		PdfModel(Statements statements, CustomerDirectory customers, SupplierDirectory suppliers) {
			this.statements = statements;
			this.customers = customers;
			this.suppliers = suppliers;
		}

		PrintStatement customer(long id, LocalDate from, LocalDate to) {
			StatementDto.Statement s = statements.customer(id, from, to);
			CustomerDirectory.CustomerInfo c = customers.customer(id).orElseThrow(Errors::notFound);
			return model(s, true, new PrintDocument.Party(c.name(), c.address(), c.wilaya(), c.rc(), c.nif(), c.nis(),
					c.ai(), c.taxRegime(), c.tvaExempt()));
		}

		PrintStatement supplier(long id, LocalDate from, LocalDate to) {
			StatementDto.Statement s = statements.supplier(id, from, to);
			SupplierDirectory.SupplierInfo p = suppliers.supplier(id).orElseThrow(Errors::notFound);
			return model(s, false, new PrintDocument.Party(p.name(), p.address(), p.wilaya(), p.rc(), p.nif(), p.nis(),
					p.ai(), null, false));
		}

		private static PrintStatement model(StatementDto.Statement s, boolean customer, PrintDocument.Party party) {
			return new PrintStatement(customer, party, s.partnerCode(), s.from(), s.to(), AlgeriaTime.today(),
					s.currency(), s.openingBalance(),
					s.lines().stream().map(l -> new PrintStatement.Line(l.date(), l.kind(), l.number(), l.reference(),
							l.debit(), l.credit(), l.balance())).toList(),
					s.totalDebit(), s.totalCredit(), s.closingBalance());
		}

	}

}
