package dz.erp.backend.reports;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import dz.erp.backend.payments.PaymentReports;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.purchases.PurchaseReports;
import dz.erp.backend.reports.XlsxSheet.Column;
import dz.erp.backend.reports.XlsxSheet.Kind;
import dz.erp.backend.sales.SalesReports;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.security.DepotAccess;
import dz.erp.backend.shared.time.Period;
import dz.erp.backend.stock.StockReports;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Excel files of the five report screens: the same rows, columns and totals as the screen (all pages), headers in
 * the user's language. Each method runs in ONE read-only transaction and writes the file to {@code out}.
 */
@Service
@Transactional(readOnly = true)
class ReportExports {

	private final SalesReports sales;

	private final PurchaseReports purchases;

	private final StockReports stock;

	private final PaymentReports payments;

	private final CompanyDirectory companies;

	ReportExports(SalesReports sales, PurchaseReports purchases, StockReports stock, PaymentReports payments,
			CompanyDirectory companies) {
		this.sales = sales;
		this.purchases = purchases;
		this.stock = stock;
		this.payments = payments;
		this.companies = companies;
	}

	void sales(SalesReports.Filter filter, SalesReports.Dimension dim, String lang, OutputStream out) {
		List<SalesReports.SalesRow> rows = sales.allSales(filter, dim);
		SalesReports.SalesRow totals = sales.salesTotals(filter);
		boolean code = hasCode(dim.name());
		boolean product = dim == SalesReports.Dimension.PRODUCT;
		try (XlsxSheet sheet = start(lang, "title.sales", filter.period(), dim.name())) {
			List<Column> cols = new ArrayList<>();
			if (code) {
				cols.add(new Column(t(lang, "code"), Kind.TEXT, 14));
			}
			cols.add(new Column(t(lang, "dim." + dim.name()), Kind.TEXT, 36));
			if (product) {
				cols.add(new Column(t(lang, "quantity"), Kind.QUANTITY, 12));
				cols.add(new Column(t(lang, "unit"), Kind.TEXT, 8));
			}
			cols.addAll(List.of(new Column(t(lang, "documents"), Kind.INTEGER, 12),
					new Column(t(lang, "ht"), Kind.AMOUNT, 16), new Column(t(lang, "tva"), Kind.AMOUNT, 14),
					new Column(t(lang, "ttc"), Kind.AMOUNT, 16)));
			sheet.header(cols);
			for (SalesReports.SalesRow r : rows) {
				List<Object> v = new ArrayList<>();
				if (code) {
					v.add(r.code());
				}
				v.add(label(lang, r.key(), r.label(), r.labelAr(), dim.name()));
				if (product) {
					v.add(r.quantity());
					v.add(r.unit());
				}
				v.addAll(List.of(r.documents(), r.ht(), r.tva(), r.ttc()));
				sheet.row(v.toArray());
			}
			List<Object> v = new ArrayList<>();
			v.add(t(lang, "total"));
			if (code) {
				v.add(null);
			}
			if (product) {
				v.add(null);
				v.add(null);
			}
			v.addAll(List.of(totals.documents(), totals.ht(), totals.tva(), totals.ttc()));
			sheet.totals(v.toArray());
			sheet.write(out);
		}
	}

	void margins(SalesReports.Filter filter, SalesReports.MarginDimension dim, String lang, OutputStream out) {
		List<SalesReports.MarginRow> rows = sales.allMargins(filter, dim);
		SalesReports.MarginRow totals = sales.marginTotals(filter);
		boolean code = hasCode(dim.name());
		boolean product = dim == SalesReports.MarginDimension.PRODUCT;
		try (XlsxSheet sheet = start(lang, "title.margins", filter.period(), dim.name())) {
			List<Column> cols = new ArrayList<>();
			if (code) {
				cols.add(new Column(t(lang, "code"), Kind.TEXT, 14));
			}
			cols.add(new Column(t(lang, "dim." + dim.name()), Kind.TEXT, 36));
			if (product) {
				cols.add(new Column(t(lang, "quantity"), Kind.QUANTITY, 12));
				cols.add(new Column(t(lang, "unit"), Kind.TEXT, 8));
			}
			cols.addAll(List.of(new Column(t(lang, "salesHt"), Kind.AMOUNT, 16), new Column(t(lang, "cost"), Kind.AMOUNT, 16),
					new Column(t(lang, "margin"), Kind.AMOUNT, 16), new Column(t(lang, "marginPct"), Kind.PERCENT, 10)));
			sheet.header(cols);
			for (SalesReports.MarginRow r : rows) {
				List<Object> v = new ArrayList<>();
				if (code) {
					v.add(r.code());
				}
				v.add(label(lang, r.key(), r.label(), r.labelAr(), dim.name()));
				if (product) {
					v.add(r.quantity());
					v.add(r.unit());
				}
				v.addAll(java.util.Arrays.asList(r.salesHt(), r.cost(), r.margin(), r.marginPct()));
				sheet.row(v.toArray());
			}
			List<Object> v = new ArrayList<>();
			v.add(t(lang, "total"));
			if (code) {
				v.add(null);
			}
			if (product) {
				v.add(null);
				v.add(null);
			}
			v.addAll(java.util.Arrays.asList(totals.salesHt(), totals.cost(), totals.margin(), totals.marginPct()));
			sheet.totals(v.toArray());
			sheet.write(out);
		}
	}

	void purchases(PurchaseReports.Filter filter, PurchaseReports.Dimension dim, String lang, OutputStream out) {
		List<PurchaseReports.PurchaseRow> rows = purchases.allPurchases(filter, dim);
		PurchaseReports.PurchaseRow totals = purchases.purchaseTotals(filter);
		boolean code = hasCode(dim.name());
		boolean product = dim == PurchaseReports.Dimension.PRODUCT;
		try (XlsxSheet sheet = start(lang, "title.purchases", filter.period(), dim.name())) {
			List<Column> cols = new ArrayList<>();
			if (code) {
				cols.add(new Column(t(lang, "code"), Kind.TEXT, 14));
			}
			cols.add(new Column(t(lang, "dim." + dim.name()), Kind.TEXT, 36));
			if (product) {
				cols.add(new Column(t(lang, "quantity"), Kind.QUANTITY, 12));
				cols.add(new Column(t(lang, "unit"), Kind.TEXT, 8));
			}
			cols.addAll(List.of(new Column(t(lang, "documents"), Kind.INTEGER, 12),
					new Column(t(lang, "ht"), Kind.AMOUNT, 16), new Column(t(lang, "tva"), Kind.AMOUNT, 14),
					new Column(t(lang, "ttc"), Kind.AMOUNT, 16)));
			sheet.header(cols);
			for (PurchaseReports.PurchaseRow r : rows) {
				List<Object> v = new ArrayList<>();
				if (code) {
					v.add(r.code());
				}
				v.add(label(lang, r.key(), r.label(), r.labelAr(), dim.name()));
				if (product) {
					v.add(r.quantity());
					v.add(r.unit());
				}
				v.addAll(List.of(r.documents(), r.ht(), r.tva(), r.ttc()));
				sheet.row(v.toArray());
			}
			List<Object> v = new ArrayList<>();
			v.add(t(lang, "total"));
			if (code) {
				v.add(null);
			}
			if (product) {
				v.add(null);
				v.add(null);
			}
			v.addAll(List.of(totals.documents(), totals.ht(), totals.tva(), totals.ttc()));
			sheet.totals(v.toArray());
			sheet.write(out);
		}
	}

	void stockMoves(StockReports.Filter filter, StockReports.Dimension dim, String lang, OutputStream out) {
		boolean values = ReportsAccess.canSeeCost();
		List<StockReports.MoveRow> rows = stock.allMoves(filter, dim, values);
		StockReports.MoveRow totals = stock.moveTotals(filter, values);
		boolean code = hasCode(dim.name());
		boolean product = dim == StockReports.Dimension.PRODUCT;
		try (XlsxSheet sheet = start(lang, "title.stockMoves", filter.period(), dim.name())) {
			List<Column> cols = new ArrayList<>();
			if (code) {
				cols.add(new Column(t(lang, "code"), Kind.TEXT, 14));
			}
			cols.add(new Column(t(lang, "dim." + dim.name()), Kind.TEXT, 36));
			if (product) {
				cols.add(new Column(t(lang, "unit"), Kind.TEXT, 8));
			}
			cols.addAll(List.of(new Column(t(lang, "moves"), Kind.INTEGER, 12),
					new Column(t(lang, "qtyIn"), Kind.QUANTITY, 14), new Column(t(lang, "qtyOut"), Kind.QUANTITY, 14),
					new Column(t(lang, "qtyNet"), Kind.QUANTITY, 14)));
			if (values) {
				cols.addAll(List.of(new Column(t(lang, "valueIn"), Kind.AMOUNT, 16),
						new Column(t(lang, "valueOut"), Kind.AMOUNT, 16), new Column(t(lang, "valueNet"), Kind.AMOUNT, 16)));
			}
			sheet.header(cols);
			for (StockReports.MoveRow r : rows) {
				List<Object> v = new ArrayList<>();
				if (code) {
					v.add(r.code());
				}
				v.add(dim == StockReports.Dimension.TYPE ? ReportLabels.of(lang, "move", r.key())
						: label(lang, r.key(), r.label(), r.labelAr(), dim.name()));
				if (product) {
					v.add(r.unit());
				}
				v.addAll(List.of(r.moves(), r.qtyIn(), r.qtyOut(), r.qtyNet()));
				if (values) {
					v.addAll(List.of(r.valueIn(), r.valueOut(), r.valueNet()));
				}
				sheet.row(v.toArray());
			}
			List<Object> v = new ArrayList<>();
			v.add(t(lang, "total"));
			if (code) {
				v.add(null);
			}
			if (product) {
				v.add(null);
			}
			// quantities of different products do not add up: only the number of moves and the values in the totals
			v.addAll(java.util.Arrays.asList(totals.moves(), null, null, null));
			if (values) {
				v.addAll(List.of(totals.valueIn(), totals.valueOut(), totals.valueNet()));
			}
			sheet.totals(v.toArray());
			sheet.write(out);
		}
	}

	void cashJournal(long accountId, Period period, String lang, OutputStream out) {
		try (XlsxSheet sheet = new XlsxSheet(t(lang, "title.cashJournal"), ReportLabels.isArabic(lang))) {
			List<Column> cols = List.of(new Column(t(lang, "at"), Kind.DATETIME, 17), new Column(t(lang, "type"), Kind.TEXT, 22),
					new Column(t(lang, "label"), Kind.TEXT, 30), new Column(t(lang, "reference"), Kind.TEXT, 16),
					new Column(t(lang, "partner"), Kind.TEXT, 26), new Column(t(lang, "amountIn"), Kind.AMOUNT, 14),
					new Column(t(lang, "amountOut"), Kind.AMOUNT, 14), new Column(t(lang, "balance"), Kind.AMOUNT, 16),
					new Column(t(lang, "openingAmount"), Kind.AMOUNT, 14), new Column(t(lang, "expected"), Kind.AMOUNT, 14),
					new Column(t(lang, "counted"), Kind.AMOUNT, 14), new Column(t(lang, "difference"), Kind.AMOUNT, 12));
			// the account check (404) and the opening balance first, then the rows go straight into the sheet
			PaymentReports.CashJournal head = payments.cashJournal(accountId, period,
					dz.erp.backend.shared.web.ReportPage.Paging.of(0, 1));
			sheet.title(t(lang, "title.cashJournal"))
				.line(t(lang, "company", companies.currentPrintHeader().legalName()))
				.line(t(lang, "cashBox", head.accountCode() + " — " + head.accountName()))
				.line(t(lang, "period", ReportLabels.date(period.from()), ReportLabels.date(period.to())))
				.labelled(t(lang, "openingBalance"), head.openingBalance())
				.blank()
				.header(cols);
			PaymentReports.CashJournal journal = payments.cashJournalRows(accountId, period,
					r -> sheet.row(r.at(), cashType(lang, r), r.label(), r.paymentNumber(), r.partnerName(),
							r.amountIn(), r.amountOut(), r.balance(), r.openingAmount(), r.expectedAmount(),
							r.countedAmount(), r.difference()));
			PaymentReports.CashJournalRow totals = journal.page().totals();
			sheet.totals(t(lang, "total"), null, null, null, null, totals.amountIn(), totals.amountOut(),
					totals.balance(), null, null, null, totals.difference());
			sheet.blank().labelled(t(lang, "closingBalance"), totals.balance());
			sheet.write(out);
		}
	}

	/** Type column of a cash journal row: the movement kind, « Écart de caisse », or the session event. */
	static String cashType(String lang, PaymentReports.CashJournalRow r) {
		if (!"MOVEMENT".equals(r.rowType())) {
			return t(lang, "row." + r.rowType());
		}
		String type = r.adjustment() ? t(lang, "adjustment") : ReportLabels.of(lang, "kind", r.kind());
		return r.reversal() ? type + " — " + t(lang, "reversal") : type;
	}

	// ---------- helpers ----------

	/** A new sheet with its title lines: title, company, period, "grouped by", and the depots of a limited user. */
	private XlsxSheet start(String lang, String titleKey, Period period, String dimension) {
		XlsxSheet sheet = new XlsxSheet(t(lang, titleKey), ReportLabels.isArabic(lang));
		sheet.title(t(lang, titleKey))
			.line(t(lang, "company", companies.currentPrintHeader().legalName()))
			.line(t(lang, "period", ReportLabels.date(period.from()), ReportLabels.date(period.to())))
			.line(t(lang, "groupedBy", t(lang, "dim." + dimension)));
		depotsLine(lang).ifPresent(sheet::line);
		return sheet.blank();
	}

	/** "Dépôts : PRIN, BLI" when the user is limited to some depots (owner: no line). */
	Optional<String> depotsLine(String lang) {
		Optional<Set<Long>> restriction = DepotAccess.restriction();
		if (restriction.isEmpty() || CurrentUserContext.require().companyId() == null) {
			return Optional.empty();
		}
		String codes = companies.depots(restriction.get()).values().stream()
			.map(CompanyDirectory.DepotInfo::code)
			.sorted()
			.collect(Collectors.joining(", "));
		return Optional.of(t(lang, "depots", codes.isEmpty() ? "-" : codes));
	}

	private static boolean hasCode(String dimension) {
		return Set.of("CUSTOMER", "PRODUCT", "DEPOT", "SUPPLIER").contains(dimension);
	}

	/** The row label in the file's language: Arabic product name when there is one, "Sans famille", "Inconnu". */
	static String label(String lang, String key, String label, String labelAr, String dimension) {
		if ("none".equals(key)) {
			return t(lang, "FAMILY".equals(dimension) ? "noFamily" : "unknown");
		}
		if (ReportLabels.isArabic(lang) && labelAr != null && !labelAr.isBlank()) {
			return labelAr;
		}
		return label;
	}

	static String t(String lang, String key, Object... values) {
		return ReportLabels.get(lang, key, values);
	}

}
