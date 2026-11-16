package dz.erp.backend.reports;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;

import jakarta.servlet.http.HttpServletResponse;

import dz.erp.backend.shared.time.AlgeriaTime;
import dz.erp.backend.shared.time.Period;
import dz.erp.backend.shared.web.Errors;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Accountant exports (reports.accounting_export). Period: {@code month=yyyy-MM} (default: the current month), or
 * {@code from} + {@code to} for another period; {@code lang=fr|ar} for the headers.
 * <pre>
 * GET /api/reports/accounting/sales-journal.xlsx?month=          journal des ventes
 * GET /api/reports/accounting/purchase-journal.xlsx?month=       journal des achats
 * GET /api/reports/accounting/payments-journal.xlsx?month=&amp;direction=IN|OUT   encaissements / décaissements
 * GET /api/reports/accounting/vat?month=                         état de TVA (JSON, for the screen)
 * GET /api/reports/accounting/vat.xlsx?month=                    état de TVA
 * GET /api/reports/accounting/customers-annual.xlsx?year=        état clients annuel (default: this year)
 * </pre>
 */
@RestController
@RequestMapping("/api/reports/accounting")
@PreAuthorize(ReportsAccess.ACCOUNTING)
class AccountingController {

	private final AccountingExports exports;

	AccountingController(AccountingExports exports) {
		this.exports = exports;
	}

	@GetMapping("/sales-journal.xlsx")
	@PreAuthorize(ReportsAccess.ACCOUNTING)
	void salesJournal(@RequestParam(required = false) String month,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) String lang, HttpServletResponse response) {
		Period period = period(month, from, to);
		ReportController.xlsx(response, "journal-ventes", period, out -> exports.salesJournal(period, lang, out));
	}

	@GetMapping("/purchase-journal.xlsx")
	@PreAuthorize(ReportsAccess.ACCOUNTING)
	void purchaseJournal(@RequestParam(required = false) String month,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) String lang, HttpServletResponse response) {
		Period period = period(month, from, to);
		ReportController.xlsx(response, "journal-achats", period, out -> exports.purchaseJournal(period, lang, out));
	}

	@GetMapping("/payments-journal.xlsx")
	@PreAuthorize(ReportsAccess.ACCOUNTING)
	void paymentsJournal(@RequestParam(required = false) String month,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) String direction, @RequestParam(required = false) String lang,
			HttpServletResponse response) {
		Period period = period(month, from, to);
		String dir = direction == null || direction.isBlank() ? null : direction.trim().toUpperCase();
		if (dir != null && !dir.equals("IN") && !dir.equals("OUT")) {
			throw Errors.validation("direction", "IN ou OUT");
		}
		ReportController.xlsx(response, "journal-reglements", period,
				out -> exports.paymentsJournal(period, dir, lang, out));
	}

	@GetMapping("/vat")
	@PreAuthorize(ReportsAccess.ACCOUNTING)
	AccountingExports.VatSummary vat(@RequestParam(required = false) String month,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return exports.vat(period(month, from, to));
	}

	@GetMapping("/vat.xlsx")
	@PreAuthorize(ReportsAccess.ACCOUNTING)
	void vatXlsx(@RequestParam(required = false) String month,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) String lang, HttpServletResponse response) {
		Period period = period(month, from, to);
		ReportController.xlsx(response, "etat-tva", period, out -> exports.vatXlsx(period, lang, out));
	}

	@GetMapping("/customers-annual.xlsx")
	@PreAuthorize(ReportsAccess.ACCOUNTING)
	void customersAnnual(@RequestParam(required = false) Integer year, @RequestParam(required = false) String lang,
			HttpServletResponse response) {
		int y = year == null ? AlgeriaTime.today().getYear() : year;
		if (y < 2000 || y > 2100) {
			throw Errors.validation("year", "entre 2000 et 2100");
		}
		ReportController.xlsx(response, "etat-clients-" + y + ".xlsx", out -> exports.customersYear(y, lang, out));
	}

	/** {@code from} + {@code to} when given, else the month ({@code yyyy-MM}, default the current month). */
	static Period period(String month, LocalDate from, LocalDate to) {
		if (from != null || to != null) {
			if (from == null || to == null) {
				throw Errors.validation(from == null ? "from" : "to", "obligatoire avec l'autre date");
			}
			return Period.of(from, to);
		}
		if (month == null || month.isBlank()) {
			return Period.month(YearMonth.from(AlgeriaTime.today()));
		}
		try {
			return Period.month(YearMonth.parse(month.trim()));
		}
		catch (DateTimeParseException ex) {
			throw Errors.validation("month", "format AAAA-MM");
		}
	}

}
