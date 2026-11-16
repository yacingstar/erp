package dz.erp.backend.reports;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import dz.erp.backend.payments.PaymentReports;
import dz.erp.backend.platform.Permission;
import dz.erp.backend.sales.SalesReports;
import dz.erp.backend.shared.time.AlgeriaTime;
import dz.erp.backend.shared.time.Period;
import dz.erp.backend.stock.StockReports;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * GET /api/dashboard: every tile in ONE call (one read-only transaction, so all the numbers are of the same moment).
 * A tile the user may not see is {@code null} (not computed, not sent):
 * <pre>
 * sales (today, this month, same days last year), sales per day (30 days), top 5   sales.view or reports.sales
 * margin this month                                                                 reports.margins + masterdata.cost.view
 * cash in boxes                                                                     treasury.view
 * receivables (total + overdue), payables due in 7 days, cheques / traites in 7 d   payments.view
 * products below minimum, lots expiring in 30 days                                  stock.view
 * </pre>
 * Dates are Algiers dates. "Same month last year" = the same days (1st to today's day of month) one year earlier,
 * so a month in progress is compared with the same number of days.
 */
@Service
@Transactional(readOnly = true)
class Dashboard {

	/** The sales tiles; {@code lastYear*} = the compared period. */
	record SalesTiles(SalesReports.Summary today, SalesReports.Summary month, SalesReports.Summary sameMonthLastYear,
			LocalDate monthFrom, LocalDate lastYearFrom, LocalDate lastYearTo) {
	}

	record MarginTile(BigDecimal salesHt, BigDecimal cost, BigDecimal margin, BigDecimal marginPct) {
	}

	record StockTiles(long belowMinimum, StockReports.ExpiringLots expiringLots) {
	}

	record View(LocalDate today, SalesTiles sales, MarginTile margin, PaymentReports.CashInBoxes cash,
			PaymentReports.Receivables receivables, PaymentReports.PayablesDue payablesDue,
			PaymentReports.InstrumentsDue instrumentsDue, StockTiles stock, List<SalesReports.DayAmount> salesPerDay,
			List<SalesReports.Top> topProducts, List<SalesReports.Top> topCustomers) {
	}

	static final int TOP = 5;

	static final int CHART_DAYS = 30;

	private final SalesReports sales;

	private final PaymentReports payments;

	private final StockReports stock;

	Dashboard(SalesReports sales, PaymentReports payments, StockReports stock) {
		this.sales = sales;
		this.payments = payments;
		this.stock = stock;
	}

	View view() {
		LocalDate today = AlgeriaTime.today();
		Period month = new Period(YearMonth.from(today).atDay(1), today);
		Period next7 = new Period(today, today.plusDays(7));

		boolean salesTiles = ReportsAccess.has(Permission.SALES_VIEW) || ReportsAccess.has(Permission.REPORTS_SALES);
		SalesTiles salesView = null;
		List<SalesReports.DayAmount> perDay = null;
		List<SalesReports.Top> topProducts = null;
		List<SalesReports.Top> topCustomers = null;
		if (salesTiles) {
			LocalDate lastYearTo = today.minusYears(1);             // 29 Feb -> 28 Feb
			LocalDate lastYearFrom = YearMonth.from(lastYearTo).atDay(1);
			salesView = new SalesTiles(sales.summary(new Period(today, today)), sales.summary(month),
					sales.summary(new Period(lastYearFrom, lastYearTo)), month.from(), lastYearFrom, lastYearTo);
			perDay = sales.perDay(new Period(today.minusDays(CHART_DAYS - 1L), today));
			topProducts = sales.topProducts(month, TOP);
			topCustomers = sales.topCustomers(month, TOP);
		}

		MarginTile margin = null;
		if (ReportsAccess.has(Permission.REPORTS_MARGINS) && ReportsAccess.canSeeCost()) {
			SalesReports.MarginRow m = sales.marginTotals(SalesReports.Filter.of(month));
			margin = new MarginTile(m.salesHt(), m.cost(), m.margin(), m.marginPct());
		}

		PaymentReports.CashInBoxes cash = ReportsAccess.has(Permission.TREASURY_VIEW) ? payments.cashInBoxes() : null;

		boolean paymentsView = ReportsAccess.has(Permission.PAYMENTS_VIEW);
		PaymentReports.Receivables receivables = paymentsView ? payments.receivables(today) : null;
		PaymentReports.PayablesDue payables = paymentsView ? payments.payablesDue(next7) : null;
		PaymentReports.InstrumentsDue instruments = paymentsView ? payments.instrumentsDue(next7) : null;

		StockTiles stockView = ReportsAccess.has(Permission.STOCK_VIEW)
				? new StockTiles(stock.belowMinimumCount(), stock.expiringLots(new Period(today, today.plusDays(30))))
				: null;

		return new View(today, salesView, margin, cash, receivables, payables, instruments, stockView, perDay,
				topProducts, topCustomers);
	}

}
