package dz.erp.backend.reports;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import dz.erp.backend.payments.PaymentReports;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.purchases.PurchaseReports;
import dz.erp.backend.reports.XlsxSheet.Column;
import dz.erp.backend.reports.XlsxSheet.Kind;
import dz.erp.backend.sales.SalesReports;
import dz.erp.backend.shared.time.Period;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The accountant exports (reports.accounting_export), one Excel sheet each, for a period (a month by default):
 * <ul>
 *   <li>sales journal: every validated invoice / credit note (credit notes NEGATIVE), customer snapshot with NIF / RC /
 *       AI, HT and TVA per rate, stamp duty, TTC, payment method;</li>
 *   <li>purchase journal: the same for supplier invoices / credit notes, with the supplier's invoice number and date and
 *       whether the TVA is deductible;</li>
 *   <li>payments journal: every validated payment IN / OUT with its method, instrument, account and the invoices it
 *       pays;</li>
 *   <li>TVA summary of the month (also as JSON for the screen): TVA collected per rate - TVA deductible per rate (a
 *       NORMAL company), net to pay; an IFU company: "la TVA ne s'applique pas";</li>
 *   <li>annual customer statement: per customer of a year, name, NIF, RC, AI, address, HT, TVA, stamp duty, TTC.</li>
 * </ul>
 * The journals are read by chunks and written with the streaming writer: the file of a big month never sits in memory.
 * Columns and the TVA summary are to be checked with the accountant (BLUEPRINT Accountant checklist).
 */
@Service
@Transactional(readOnly = true)
class AccountingExports {

	/** One TVA rate of the summary. {@code balance} = collected - deductible. */
	record VatRate(BigDecimal ratePct, BigDecimal salesBase, BigDecimal collected, BigDecimal purchasesBase,
			BigDecimal deductible, BigDecimal balance) {
	}

	/**
	 * @param applies false for an IFU company: no TVA at all (rates empty, amounts 0)
	 * @param net     collected - deductible: &gt; 0 = to pay, &lt; 0 = a TVA credit
	 */
	record VatSummary(LocalDate from, LocalDate to, String companyRegime, boolean applies, List<VatRate> rates,
			BigDecimal collected, BigDecimal deductible, BigDecimal net, BigDecimal stampDuty, long salesDocuments) {
	}

	private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

	private final SalesReports sales;

	private final PurchaseReports purchases;

	private final PaymentReports payments;

	private final CompanyDirectory companies;

	private final ReportExports reports;

	AccountingExports(SalesReports sales, PurchaseReports purchases, PaymentReports payments,
			CompanyDirectory companies, ReportExports reports) {
		this.sales = sales;
		this.purchases = purchases;
		this.payments = payments;
		this.companies = companies;
		this.reports = reports;
	}

	// ---------- sales journal ----------

	void salesJournal(Period period, String lang, OutputStream out) {
		List<BigDecimal> rates = sales.taxRates(period);
		List<BigDecimal> tvaRates = rates.stream().filter(r -> r.signum() > 0).toList();
		try (XlsxSheet sheet = start(lang, "title.salesJournal", period)) {
			List<Column> cols = new ArrayList<>(List.of(col(lang, "date", Kind.DATE, 11), col(lang, "number", Kind.TEXT, 16),
					col(lang, "type", Kind.TEXT, 10), col(lang, "sourceInvoice", Kind.TEXT, 16),
					col(lang, "customer", Kind.TEXT, 30), col(lang, "nif", Kind.TEXT, 18), col(lang, "rc", Kind.TEXT, 16),
					col(lang, "ai", Kind.TEXT, 14)));
			rates.forEach(r -> cols.add(new Column(t(lang, "htRate", ReportLabels.rate(r)), Kind.AMOUNT, 14)));
			tvaRates.forEach(r -> cols.add(new Column(t(lang, "tvaRate", ReportLabels.rate(r)), Kind.AMOUNT, 13)));
			cols.addAll(List.of(col(lang, "stampDuty", Kind.AMOUNT, 12), col(lang, "totalHt", Kind.AMOUNT, 15),
					col(lang, "totalTva", Kind.AMOUNT, 14), col(lang, "totalTtc", Kind.AMOUNT, 15),
					col(lang, "paymentMethod", Kind.TEXT, 13)));
			sheet.header(cols);
			Sums sums = new Sums(rates.size() + tvaRates.size() + 4);
			sales.journal(period, d -> {
				Map<BigDecimal, SalesReports.RateAmount> byRate = d.rates().stream()
					.collect(Collectors.toMap(SalesReports.RateAmount::ratePct, r -> r));
				List<Object> v = new ArrayList<>(List.of(d.docDate(), d.number(), t(lang, "doc." + d.docType())));
				v.add(d.sourceNumber());
				v.addAll(java.util.Arrays.asList(d.customerName(), d.customerNif(), d.customerRc(), d.customerAi()));
				List<BigDecimal> amounts = new ArrayList<>();
				rates.forEach(r -> amounts.add(byRate.containsKey(r) ? byRate.get(r).baseHt() : null));
				tvaRates.forEach(r -> amounts.add(byRate.containsKey(r) ? byRate.get(r).tva() : null));
				amounts.addAll(List.of(d.stampDuty(), d.totalHt(), d.totalTva(), d.totalTtc()));
				sums.add(amounts);
				v.addAll(amounts);
				v.add(ReportLabels.of(lang, "method", d.paymentMethod()));
				sheet.row(v.toArray());
			});
			sheet.totals(sums.row(t(lang, "total"), 8).toArray());
			sheet.write(out);
		}
	}

	// ---------- purchase journal ----------

	void purchaseJournal(Period period, String lang, OutputStream out) {
		List<BigDecimal> rates = purchases.taxRates(period);
		List<BigDecimal> tvaRates = rates.stream().filter(r -> r.signum() > 0).toList();
		try (XlsxSheet sheet = start(lang, "title.purchaseJournal", period)) {
			List<Column> cols = new ArrayList<>(List.of(col(lang, "date", Kind.DATE, 11), col(lang, "number", Kind.TEXT, 16),
					col(lang, "type", Kind.TEXT, 10), col(lang, "sourceInvoice", Kind.TEXT, 16),
					col(lang, "supplierInvoiceNumber", Kind.TEXT, 18), col(lang, "supplierInvoiceDate", Kind.DATE, 12),
					col(lang, "supplier", Kind.TEXT, 30), col(lang, "nif", Kind.TEXT, 18), col(lang, "rc", Kind.TEXT, 16),
					col(lang, "ai", Kind.TEXT, 14)));
			rates.forEach(r -> cols.add(new Column(t(lang, "htRate", ReportLabels.rate(r)), Kind.AMOUNT, 14)));
			tvaRates.forEach(r -> cols.add(new Column(t(lang, "tvaRate", ReportLabels.rate(r)), Kind.AMOUNT, 13)));
			cols.addAll(List.of(col(lang, "stampDuty", Kind.AMOUNT, 12), col(lang, "totalHt", Kind.AMOUNT, 15),
					col(lang, "totalTva", Kind.AMOUNT, 14), col(lang, "totalTtc", Kind.AMOUNT, 15),
					col(lang, "paymentMethod", Kind.TEXT, 13), col(lang, "deductible", Kind.TEXT, 12)));
			sheet.header(cols);
			Sums sums = new Sums(rates.size() + tvaRates.size() + 4);
			purchases.journal(period, d -> {
				Map<BigDecimal, PurchaseReports.RateAmount> byRate = d.rates().stream()
					.collect(Collectors.toMap(PurchaseReports.RateAmount::ratePct, r -> r));
				List<Object> v = new ArrayList<>(List.of(d.docDate(), d.number(), t(lang, "doc." + d.docType())));
				v.addAll(java.util.Arrays.asList(d.sourceNumber(), d.supplierInvoiceNumber(), d.supplierInvoiceDate(),
						d.supplierName(), d.supplierNif(), d.supplierRc(), d.supplierAi()));
				List<BigDecimal> amounts = new ArrayList<>();
				rates.forEach(r -> amounts.add(byRate.containsKey(r) ? byRate.get(r).baseHt() : null));
				tvaRates.forEach(r -> amounts.add(byRate.containsKey(r) ? byRate.get(r).tva() : null));
				amounts.addAll(List.of(d.stampDuty(), d.totalHt(), d.totalTva(), d.totalTtc()));
				sums.add(amounts);
				v.addAll(amounts);
				v.add(ReportLabels.of(lang, "method", d.paymentMethod()));
				v.add(t(lang, "NORMAL".equals(d.companyTaxRegime()) ? "yes" : "no"));
				sheet.row(v.toArray());
			});
			sheet.totals(sums.row(t(lang, "total"), 10).toArray());
			sheet.write(out);
		}
	}

	// ---------- payments journal ----------

	void paymentsJournal(Period period, String direction, String lang, OutputStream out) {
		try (XlsxSheet sheet = start(lang, "title.paymentsJournal", period)) {
			sheet.header(List.of(col(lang, "date", Kind.DATE, 11), col(lang, "number", Kind.TEXT, 16),
					col(lang, "direction", Kind.TEXT, 14), col(lang, "partner", Kind.TEXT, 30),
					col(lang, "method", Kind.TEXT, 11), col(lang, "instrumentNumber", Kind.TEXT, 16),
					col(lang, "instrumentBank", Kind.TEXT, 14), col(lang, "dueDate", Kind.DATE, 11),
					col(lang, "instrumentStatus", Kind.TEXT, 16), col(lang, "amount", Kind.AMOUNT, 15),
					col(lang, "account", Kind.TEXT, 24), col(lang, "allocations", Kind.TEXT, 50)));
			BigDecimal[] totals = { ZERO, ZERO };
			payments.paymentsJournal(period, direction, p -> {
				if (!p.bounced()) {
					int i = "IN".equals(p.direction()) ? 0 : 1;
					totals[i] = totals[i].add(p.amount());
				}
				String account = p.accountCode() == null ? null : p.accountCode() + " — " + p.accountName();
				String allocated = p.allocations().stream()
					.map(a -> (a.openingBalance() ? t(lang, "allocatedOpening") : a.number()) + " ("
							+ ReportLabels.amount(a.amount()) + ")")
					.collect(Collectors.joining(" ; "));
				sheet.row(p.paymentDate(), p.number(), t(lang, "direction." + p.direction()), p.partnerName(),
						ReportLabels.of(lang, "method", p.method()), p.instrumentNumber(), p.instrumentBank(),
						p.instrumentDueDate(), ReportLabels.of(lang, "status", p.instrumentStatus()), p.amount(), account,
						allocated.isEmpty() ? null : allocated);
			});
			if (direction == null || direction.equals("IN")) {
				sheet.totals(t(lang, "totalIn"), null, null, null, null, null, null, null, null, totals[0]);
			}
			if (direction == null || direction.equals("OUT")) {
				sheet.totals(t(lang, "totalOut"), null, null, null, null, null, null, null, null, totals[1]);
			}
			sheet.write(out);
		}
	}

	// ---------- TVA summary ----------

	VatSummary vat(Period period) {
		String regime = companies.currentTaxRegime();
		if (!"NORMAL".equals(regime)) {
			return new VatSummary(period.from(), period.to(), regime, false, List.of(), ZERO, ZERO, ZERO, ZERO, 0);
		}
		SalesReports.VatCollected collected = sales.vatCollected(period);
		List<PurchaseReports.RateAmount> deductible = purchases.vatDeductible(period);
		Map<BigDecimal, BigDecimal[]> byRate = new TreeMap<>();     // rate -> sales base, collected, purchases base, deductible
		collected.rates().forEach(r -> byRate.computeIfAbsent(r.ratePct(), k -> zeros())[0] = r.baseHt());
		collected.rates().forEach(r -> byRate.get(r.ratePct())[1] = r.tva());
		deductible.forEach(r -> byRate.computeIfAbsent(r.ratePct(), k -> zeros())[2] = r.baseHt());
		deductible.forEach(r -> byRate.get(r.ratePct())[3] = r.tva());
		List<VatRate> rates = new ArrayList<>();
		BigDecimal totalCollected = ZERO;
		BigDecimal totalDeductible = ZERO;
		for (Map.Entry<BigDecimal, BigDecimal[]> e : byRate.entrySet()) {
			BigDecimal[] v = e.getValue();
			rates.add(new VatRate(e.getKey(), v[0], v[1], v[2], v[3], v[1].subtract(v[3])));
			totalCollected = totalCollected.add(v[1]);
			totalDeductible = totalDeductible.add(v[3]);
		}
		return new VatSummary(period.from(), period.to(), regime, true, rates, totalCollected, totalDeductible,
				totalCollected.subtract(totalDeductible), collected.stampDuty(), collected.documents());
	}

	void vatXlsx(Period period, String lang, OutputStream out) {
		VatSummary vat = vat(period);
		try (XlsxSheet sheet = start(lang, "title.vat", period)) {
			sheet.line(t(lang, "regime", t(lang, "regime." + vat.companyRegime()))).blank();
			if (!vat.applies()) {
				sheet.title(t(lang, "ifu"));
				sheet.write(out);
				return;
			}
			sheet.header(List.of(col(lang, "rate", Kind.PERCENT, 10), col(lang, "salesBase", Kind.AMOUNT, 18),
					col(lang, "collected", Kind.AMOUNT, 16), col(lang, "purchasesBase", Kind.AMOUNT, 18),
					col(lang, "deductibleTva", Kind.AMOUNT, 16), col(lang, "rateBalance", Kind.AMOUNT, 16)));
			BigDecimal salesBase = ZERO;
			BigDecimal purchasesBase = ZERO;
			for (VatRate r : vat.rates()) {
				sheet.row(r.ratePct(), r.salesBase(), r.collected(), r.purchasesBase(), r.deductible(), r.balance());
				salesBase = salesBase.add(r.salesBase());
				purchasesBase = purchasesBase.add(r.purchasesBase());
			}
			sheet.totals(t(lang, "total"), salesBase, vat.collected(), purchasesBase, vat.deductible(), vat.net());
			sheet.blank();
			if (vat.net().signum() >= 0) {
				sheet.labelled(t(lang, "netToPay"), vat.net());
			}
			else {
				sheet.labelled(t(lang, "vatCredit"), vat.net().negate());
			}
			sheet.labelled(t(lang, "stampCollected"), vat.stampDuty());
			sheet.blank().line(t(lang, "vatNote"));
			sheet.write(out);
		}
	}

	// ---------- annual customer statement ----------

	void customersYear(int year, String lang, OutputStream out) {
		Period period = Period.year(year);
		List<SalesReports.CustomerYear> rows = sales.customerTotals(period);
		try (XlsxSheet sheet = new XlsxSheet(t(lang, "title.customersYear"), ReportLabels.isArabic(lang))) {
			sheet.title(t(lang, "title.customersYear") + " " + year)
				.line(t(lang, "company", companies.currentPrintHeader().legalName()))
				.line(t(lang, "year", year));
			reports.depotsLine(lang).ifPresent(sheet::line);
			sheet.blank().header(List.of(col(lang, "code", Kind.TEXT, 12), col(lang, "customer", Kind.TEXT, 30),
					col(lang, "nif", Kind.TEXT, 18), col(lang, "rc", Kind.TEXT, 16), col(lang, "ai", Kind.TEXT, 14),
					col(lang, "address", Kind.TEXT, 36), col(lang, "totalHt", Kind.AMOUNT, 16),
					col(lang, "tva", Kind.AMOUNT, 14), col(lang, "stampDuty", Kind.AMOUNT, 12),
					col(lang, "ttcWithStamp", Kind.AMOUNT, 16)));
			Sums sums = new Sums(4);
			for (SalesReports.CustomerYear c : rows) {
				sums.add(List.of(c.ht(), c.tva(), c.stampDuty(), c.ttc()));
				sheet.row(c.code(), c.name(), c.nif(), c.rc(), c.ai(), c.address(), c.ht(), c.tva(), c.stampDuty(),
						c.ttc());
			}
			sheet.totals(sums.row(t(lang, "total"), 6).toArray());
			sheet.write(out);
		}
	}

	// ---------- helpers ----------

	private XlsxSheet start(String lang, String titleKey, Period period) {
		XlsxSheet sheet = new XlsxSheet(t(lang, titleKey), ReportLabels.isArabic(lang));
		sheet.title(t(lang, titleKey))
			.line(t(lang, "company", companies.currentPrintHeader().legalName()))
			.line(t(lang, "period", ReportLabels.date(period.from()), ReportLabels.date(period.to())));
		reports.depotsLine(lang).ifPresent(sheet::line);
		return sheet.blank();
	}

	private static Column col(String lang, String key, Kind kind, int width) {
		return new Column(t(lang, key), kind, width);
	}

	private static String t(String lang, String key, Object... values) {
		return ReportLabels.get(lang, key, values);
	}

	private static BigDecimal[] zeros() {
		return new BigDecimal[] { ZERO, ZERO, ZERO, ZERO };
	}

	/** Column totals of the amount columns of a journal (nulls = 0). */
	private static final class Sums {

		private final BigDecimal[] values;

		Sums(int size) {
			values = new BigDecimal[size];
			java.util.Arrays.fill(values, ZERO);
		}

		void add(List<BigDecimal> amounts) {
			for (int i = 0; i < values.length; i++) {
				if (amounts.get(i) != null) {
					values[i] = values[i].add(amounts.get(i));
				}
			}
		}

		/** "Total", then {@code blanks - 1} empty cells, then the sums. */
		List<Object> row(String label, int blanks) {
			List<Object> row = new ArrayList<>();
			row.add(label);
			for (int i = 1; i < blanks; i++) {
				row.add(null);
			}
			row.addAll(List.of(values));
			return row;
		}

	}

}
