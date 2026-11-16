package dz.erp.backend.reports;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.Locale;
import java.util.function.Consumer;

import jakarta.servlet.http.HttpServletResponse;

import dz.erp.backend.payments.PaymentReports;
import dz.erp.backend.purchases.PurchaseReports;
import dz.erp.backend.sales.SalesReports;
import dz.erp.backend.shared.time.Period;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.ReportPage;
import dz.erp.backend.shared.web.ReportPage.Paging;
import dz.erp.backend.stock.StockReports;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The report screens (Rapports). Every report: a period ({@code from} / {@code to}, both included, default = this
 * month), filters, {@code groupBy}, one page of rows ({@code page}, {@code size} &lt;= 200) + the totals of ALL rows;
 * the {@code .xlsx} twin has the same columns and every row ({@code lang=fr|ar}: headers' language).
 * <pre>
 * GET /api/reports/sales[.xlsx]?groupBy=DAY|MONTH|CUSTOMER|PRODUCT|FAMILY|DEPOT|CREATED_BY|VALIDATED_BY
 *                              &amp;depotId=&amp;customerId=&amp;familyId=                       reports.sales
 * GET /api/reports/margins[.xlsx]?groupBy=PRODUCT|FAMILY|CUSTOMER&amp;depotId=&amp;customerId=&amp;familyId=
 *                                                                reports.margins + masterdata.cost.view
 * GET /api/reports/purchases[.xlsx]?groupBy=SUPPLIER|PRODUCT|DAY|MONTH&amp;depotId=&amp;supplierId=  purchases.view
 * GET /api/reports/stock-moves[.xlsx]?groupBy=PRODUCT|DEPOT|TYPE|DAY|MONTH&amp;depotId=&amp;moveType=&amp;familyId=
 *                                                                reports.stock (values: + masterdata.cost.view)
 * GET /api/reports/cash-journal[.xlsx]?accountId=                                       reports.finance
 * GET /api/reports/cash-journal/accounts   the cash boxes of the select (id, code, name)  reports.finance
 * </pre>
 */
@RestController
@RequestMapping("/api/reports")
class ReportController {

	private final SalesReports sales;

	private final PurchaseReports purchases;

	private final StockReports stock;

	private final PaymentReports payments;

	private final ReportExports exports;

	ReportController(SalesReports sales, PurchaseReports purchases, StockReports stock, PaymentReports payments,
			ReportExports exports) {
		this.sales = sales;
		this.purchases = purchases;
		this.stock = stock;
		this.payments = payments;
		this.exports = exports;
	}

	// ---------- sales ----------

	@GetMapping("/sales")
	@PreAuthorize(ReportsAccess.SALES)
	ReportPage<SalesReports.SalesRow> sales(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "DAY") String groupBy, @RequestParam(required = false) Long depotId,
			@RequestParam(required = false) Long customerId, @RequestParam(required = false) Long familyId,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
		return sales.sales(new SalesReports.Filter(Period.of(from, to), depotId, customerId, familyId),
				dimension(SalesReports.Dimension.class, groupBy), Paging.of(page, size));
	}

	@GetMapping("/sales.xlsx")
	@PreAuthorize(ReportsAccess.SALES)
	void salesXlsx(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "DAY") String groupBy, @RequestParam(required = false) Long depotId,
			@RequestParam(required = false) Long customerId, @RequestParam(required = false) Long familyId,
			@RequestParam(required = false) String lang, HttpServletResponse response) {
		Period period = Period.of(from, to);
		SalesReports.Dimension dim = dimension(SalesReports.Dimension.class, groupBy);
		xlsx(response, "ventes", period,
				out -> exports.sales(new SalesReports.Filter(period, depotId, customerId, familyId), dim, lang, out));
	}

	// ---------- margins ----------

	@GetMapping("/margins")
	@PreAuthorize(ReportsAccess.MARGINS)
	ReportPage<SalesReports.MarginRow> margins(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "PRODUCT") String groupBy, @RequestParam(required = false) Long depotId,
			@RequestParam(required = false) Long customerId, @RequestParam(required = false) Long familyId,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
		return sales.margins(new SalesReports.Filter(Period.of(from, to), depotId, customerId, familyId),
				dimension(SalesReports.MarginDimension.class, groupBy), Paging.of(page, size));
	}

	@GetMapping("/margins.xlsx")
	@PreAuthorize(ReportsAccess.MARGINS)
	void marginsXlsx(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "PRODUCT") String groupBy, @RequestParam(required = false) Long depotId,
			@RequestParam(required = false) Long customerId, @RequestParam(required = false) Long familyId,
			@RequestParam(required = false) String lang, HttpServletResponse response) {
		Period period = Period.of(from, to);
		SalesReports.MarginDimension dim = dimension(SalesReports.MarginDimension.class, groupBy);
		xlsx(response, "marges", period,
				out -> exports.margins(new SalesReports.Filter(period, depotId, customerId, familyId), dim, lang, out));
	}

	// ---------- purchases ----------

	@GetMapping("/purchases")
	@PreAuthorize(ReportsAccess.PURCHASES)
	ReportPage<PurchaseReports.PurchaseRow> purchases(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "SUPPLIER") String groupBy, @RequestParam(required = false) Long depotId,
			@RequestParam(required = false) Long supplierId, @RequestParam(required = false) Integer page,
			@RequestParam(required = false) Integer size) {
		return purchases.purchases(new PurchaseReports.Filter(Period.of(from, to), depotId, supplierId),
				dimension(PurchaseReports.Dimension.class, groupBy), Paging.of(page, size));
	}

	@GetMapping("/purchases.xlsx")
	@PreAuthorize(ReportsAccess.PURCHASES)
	void purchasesXlsx(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "SUPPLIER") String groupBy, @RequestParam(required = false) Long depotId,
			@RequestParam(required = false) Long supplierId, @RequestParam(required = false) String lang,
			HttpServletResponse response) {
		Period period = Period.of(from, to);
		PurchaseReports.Dimension dim = dimension(PurchaseReports.Dimension.class, groupBy);
		xlsx(response, "achats", period,
				out -> exports.purchases(new PurchaseReports.Filter(period, depotId, supplierId), dim, lang, out));
	}

	// ---------- stock movements ----------

	@GetMapping("/stock-moves")
	@PreAuthorize(ReportsAccess.STOCK)
	ReportPage<StockReports.MoveRow> stockMoves(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "PRODUCT") String groupBy, @RequestParam(required = false) Long depotId,
			@RequestParam(required = false) String moveType, @RequestParam(required = false) Long familyId,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
		return stock.moves(new StockReports.Filter(Period.of(from, to), depotId, blankToNull(moveType), familyId),
				dimension(StockReports.Dimension.class, groupBy), ReportsAccess.canSeeCost(), Paging.of(page, size));
	}

	@GetMapping("/stock-moves.xlsx")
	@PreAuthorize(ReportsAccess.STOCK)
	void stockMovesXlsx(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "PRODUCT") String groupBy, @RequestParam(required = false) Long depotId,
			@RequestParam(required = false) String moveType, @RequestParam(required = false) Long familyId,
			@RequestParam(required = false) String lang, HttpServletResponse response) {
		Period period = Period.of(from, to);
		StockReports.Dimension dim = dimension(StockReports.Dimension.class, groupBy);
		xlsx(response, "mouvements-stock", period, out -> exports.stockMoves(
				new StockReports.Filter(period, depotId, blankToNull(moveType), familyId), dim, lang, out));
	}

	// ---------- cash journal ----------

	@GetMapping("/cash-journal")
	@PreAuthorize(ReportsAccess.FINANCE)
	PaymentReports.CashJournal cashJournal(@RequestParam long accountId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
		return payments.cashJournal(accountId, Period.of(from, to), Paging.of(page, size));
	}

	/** The cash boxes the journal can show: readable with reports.finance alone (report 23 remark 4). */
	@GetMapping("/cash-journal/accounts")
	@PreAuthorize(ReportsAccess.FINANCE)
	java.util.List<PaymentReports.CashBox> cashJournalAccounts() {
		return payments.cashBoxes();
	}

	@GetMapping("/cash-journal.xlsx")
	@PreAuthorize(ReportsAccess.FINANCE)
	void cashJournalXlsx(@RequestParam long accountId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) String lang, HttpServletResponse response) {
		Period period = Period.of(from, to);
		xlsx(response, "journal-caisse", period, out -> exports.cashJournal(accountId, period, lang, out));
	}

	// ---------- helpers ----------

	static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

	/**
	 * Writes an .xlsx answer: {@code writer} builds the whole workbook (in its own read-only transaction) and only at
	 * the end zips it into the response, so an error (404, 403...) is still answered as JSON.
	 */
	static void xlsx(HttpServletResponse response, String name, Period period, Consumer<OutputStream> writer) {
		xlsx(response, name + "-" + period.from() + "_" + period.to() + ".xlsx", writer);
	}

	static void xlsx(HttpServletResponse response, String fileName, Consumer<OutputStream> writer) {
		// the file headers are set at the FIRST byte written: before that, an error is a normal JSON error answer
		OutputStream out = new OutputStream() {

			private OutputStream target;

			private OutputStream target() throws IOException {
				if (target == null) {
					response.setContentType(XLSX);
					response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
							ContentDisposition.attachment().filename(fileName).build().toString());
					target = response.getOutputStream();
				}
				return target;
			}

			@Override
			public void write(int b) throws IOException {
				target().write(b);
			}

			@Override
			public void write(byte[] bytes, int offset, int length) throws IOException {
				target().write(bytes, offset, length);
			}

			@Override
			public void flush() throws IOException {
				if (target != null) {
					target.flush();
				}
			}

		};
		writer.accept(out);
		try {
			out.flush();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	static <E extends Enum<E>> E dimension(Class<E> type, String value) {
		try {
			return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
		}
		catch (IllegalArgumentException ex) {
			throw Errors.validation("groupBy", "valeurs possibles : " + java.util.Arrays.toString(type.getEnumConstants()));
		}
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}

}
