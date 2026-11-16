package dz.erp.backend.reports;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;

import org.springframework.test.web.servlet.MvcResult;

/**
 * PART 4 measure (report 23), only with {@code -Dperf=true} (it adds ~1 minute):
 * {@code .\mvnw test -Dtest=ReportsPerformanceTests -Dperf=true}.
 * <p>
 * One company with 500 products (10 families), 200 customers, 5 000 validated invoices x 10 lines = 50 000 sales lines
 * in the previous month, their 50 000 SALE_OUT stock moves and 5 000 cash payments allocated to them, all inserted by
 * SQL (as the database owner: the API would take far too long). Then every report screen (first page) and every
 * export of that month is called through the real HTTP chain (RLS on, erp_app) and timed. The times, and the plans
 * of the main queries (EXPLAIN), are printed and written to target/report-samples/performance.txt.
 */
@EnabledIfSystemProperty(named = "perf", matches = "true")
class ReportsPerformanceTests extends ReportsTestBase {

	private static final int INVOICES = 5_000;

	private static final int LINES = 10;

	@Test
	void fiftyThousandSalesLines() throws IOException {
		Shop s = shop("Rapports performance");
		long t = s.tenant().tenantId();
		long c = s.companyId();
		long depot = s.depotId();
		YearMonth month = YearMonth.from(today()).minusMonths(1);
		LocalDate start = month.atDay(1);
		long t0 = System.nanoTime();
		db.sql("UPDATE company SET allow_negative_stock = TRUE WHERE id = ?").param(c).update();
		db.sql("""
				INSERT INTO product_family (tenant_id, company_id, name)
				SELECT ?, ?, 'Famille ' || g FROM generate_series(1, 10) g""").params(t, c).update();
		db.sql("""
				INSERT INTO product (tenant_id, company_id, code, name_fr, family_id, base_unit_id, tax_rate_id, cost_price)
				SELECT ?, ?, 'PP' || lpad(g::text, 4, '0'), 'Produit perf ' || g,
				       (SELECT id FROM product_family WHERE company_id = ? ORDER BY id OFFSET g % 10 LIMIT 1), ?, ?, 50
				  FROM generate_series(1, 500) g""").params(t, c, c, s.unitId(), s.tva19()).update();
		long level = gros(s);
		db.sql("""
				INSERT INTO customer (tenant_id, company_id, code, name, price_level_id, nif, rc, ai, address)
				SELECT ?, ?, 'CP' || lpad(g::text, 4, '0'), 'Client perf ' || g, ?, 'NIF' || g, 'RC' || g, 'AI' || g, 'Rue ' || g
				  FROM generate_series(1, 200) g""").params(t, c, level).update();
		db.sql("""
				WITH cs AS (SELECT array_agg(id ORDER BY id) AS a FROM customer WHERE company_id = ? AND code LIKE 'CP%')
				INSERT INTO sales_document (tenant_id, company_id, doc_type, status, number, doc_date, depot_id, customer_id,
				       price_level_id, customer_name, customer_nif, customer_rc, customer_ai, customer_tax_regime,
				       customer_tva_exempt, company_tax_regime, payment_method, subtotal_ht, total_ht, total_tva, total_ttc,
				       validated_at)
				SELECT ?, ?, 'INVOICE', 'VALIDATED', 'FA-P-' || lpad(g::text, 6, '0'), ?::date + (g % 28), ?,
				       cs.a[1 + g % 200], ?, 'Client perf', 'NIF', 'RC', 'AI', 'NORMAL', FALSE, 'NORMAL', 'TERM',
				       10000, 10000, 1900, 11900, now()
				  FROM generate_series(1, ?) g, cs""").params(c, t, c, start, depot, level, INVOICES).update();
		db.sql("""
				WITH ps AS (SELECT array_agg(id ORDER BY id) AS a FROM product WHERE company_id = ? AND code LIKE 'PP%')
				INSERT INTO sales_document_line (tenant_id, company_id, document_id, line_no, product_id, description,
				       quantity, qty_base, unit_price_ht, tax_rate_id, tax_rate_pct, line_total_ht, unit_cost)
				SELECT ?, ?, d.id, n, ps.a[1 + (d.id * 10 + n) % 500], 'Produit perf', 10, 10, 100, ?, 19, 1000, 50
				  FROM sales_document d, generate_series(1, ?) n, ps
				 WHERE d.company_id = ? AND d.number LIKE 'FA-P-%'""").params(c, t, c, s.tva19(), LINES, c).update();
		db.sql("""
				INSERT INTO stock_move (tenant_id, company_id, depot_id, product_id, move_type, quantity, unit_cost,
				       sales_line_id, move_date)
				SELECT ?, ?, ?, l.product_id, 'SALE_OUT', -l.qty_base, 50, l.id,
				       (d.doc_date + time '10:00') AT TIME ZONE 'Africa/Algiers'
				  FROM sales_document_line l JOIN sales_document d ON d.id = l.document_id
				 WHERE d.company_id = ? AND d.number LIKE 'FA-P-%'
				 ORDER BY l.product_id, l.id""").params(t, c, depot, c).update();
		db.sql("""
				INSERT INTO payment (tenant_id, company_id, direction, customer_id, number, status, payment_date, method,
				       amount, treasury_account_id, validated_at, partner_name)
				SELECT ?, ?, 'IN', d.customer_id, 'RC-P-' || substr(d.number, 6), 'VALIDATED', d.doc_date, 'CASH',
				       d.total_ttc, ?, now(), d.customer_name
				  FROM sales_document d WHERE d.company_id = ? AND d.number LIKE 'FA-P-%'""")
			.params(t, c, cashBox(s), c).update();
		db.sql("""
				INSERT INTO payment_allocation (tenant_id, company_id, payment_id, sales_document_id, amount)
				SELECT ?, ?, p.id, d.id, p.amount
				  FROM payment p JOIN sales_document d ON d.company_id = p.company_id AND d.number = 'FA-P-' || substr(p.number, 6)
				 WHERE p.company_id = ? AND p.number LIKE 'RC-P-%'""").params(t, c, c).update();
		db.sql("ANALYZE").update();
		long lines = db.sql("SELECT COUNT(*) FROM sales_document_line WHERE company_id = ?").param(c).query(Long.class).single();
		assertThat(lines).isEqualTo((long) INVOICES * LINES);
		List<String> out = new ArrayList<>();
		out.add("dataset: %d invoices, %d sales lines, %d stock moves, %d payments, inserted in %d ms".formatted(INVOICES,
				lines, lines, INVOICES, (System.nanoTime() - t0) / 1_000_000));

		String period = "from=" + month.atDay(1) + "&to=" + month.atEndOfMonth();
		Api owner = s.owner();
		owner.get("/api/reports/sales?" + period);                     // warm-up (JIT, connection pool)
		JsonNode sales = owner.get("/api/reports/sales?groupBy=PRODUCT&" + period).body();
		assertThat(sales.at("/totals/ht").decimalValue()).isEqualByComparingTo("50000000.00");
		assertThat(sales.at("/totals/tva").decimalValue()).isEqualByComparingTo("9500000.00");
		for (String url : List.of("/api/reports/sales?groupBy=DAY&" + period, "/api/reports/sales?groupBy=CUSTOMER&" + period,
				"/api/reports/sales?groupBy=PRODUCT&" + period, "/api/reports/sales?groupBy=FAMILY&" + period,
				"/api/reports/sales?groupBy=VALIDATED_BY&" + period, "/api/reports/margins?groupBy=PRODUCT&" + period,
				"/api/reports/margins?groupBy=FAMILY&" + period, "/api/reports/stock-moves?groupBy=PRODUCT&" + period,
				"/api/reports/stock-moves?groupBy=DAY&" + period,
				"/api/reports/cash-journal?accountId=" + cashBox(s) + "&" + period, "/api/dashboard",
				"/api/reports/accounting/vat?month=" + month)) {
			out.add(time(owner, url, false));
		}
		for (String url : List.of("/api/reports/sales.xlsx?groupBy=PRODUCT&" + period,
				"/api/reports/margins.xlsx?groupBy=CUSTOMER&" + period,
				"/api/reports/stock-moves.xlsx?groupBy=PRODUCT&" + period,
				"/api/reports/accounting/sales-journal.xlsx?month=" + month,
				"/api/reports/accounting/payments-journal.xlsx?month=" + month,
				"/api/reports/accounting/vat.xlsx?month=" + month,
				"/api/reports/accounting/customers-annual.xlsx?year=" + month.getYear())) {
			out.add(time(owner, url, true));
		}
		out.add("");
		out.add(explain("sales report (lines of the period, grouped by product)", """
				SELECT l.product_id, SUM(l.line_total_ht) FROM sales_document d
				  JOIN sales_document_line l ON l.company_id = d.company_id AND l.document_id = d.id
				 WHERE d.company_id = %d AND d.status = 'VALIDATED' AND d.doc_type IN ('INVOICE', 'CREDIT_NOTE')
				   AND d.doc_date BETWEEN '%s' AND '%s' GROUP BY 1""".formatted(c, month.atDay(1), month.atEndOfMonth())));
		out.add(explain("sales journal chunk (keyset)", """
				SELECT d.id FROM sales_document d
				 WHERE d.company_id = %d AND d.status = 'VALIDATED' AND d.doc_type IN ('INVOICE', 'CREDIT_NOTE')
				   AND d.doc_date BETWEEN '%s' AND '%s' AND (d.doc_date, d.number, d.id) > ('%s', 'FA-P-002000', 0)
				 ORDER BY d.doc_date, d.number, d.id LIMIT 500""".formatted(c, month.atDay(1), month.atEndOfMonth(),
				month.atDay(10))));
		out.add(explain("stock movements of the period", """
				SELECT product_id, SUM(quantity) FROM stock_move
				 WHERE company_id = %d AND move_date >= '%s' AND move_date < '%s' GROUP BY 1"""
			.formatted(c, month.atDay(1), month.plusMonths(1).atDay(1))));
		out.add(explain("payments journal chunk", """
				SELECT p.id FROM payment p WHERE p.company_id = %d AND p.status = 'VALIDATED'
				   AND p.payment_date BETWEEN '%s' AND '%s' ORDER BY p.payment_date, p.number, p.id LIMIT 500"""
			.formatted(c, month.atDay(1), month.atEndOfMonth())));
		out.forEach(System.out::println);
		Files.createDirectories(SAMPLES);
		Files.write(SAMPLES.resolve("performance.txt"), out);
	}

	private String time(Api api, String url, boolean xlsx) {
		long start = System.nanoTime();
		MvcResult result = api.raw(url);
		long ms = (System.nanoTime() - start) / 1_000_000;
		assertThat(result.getResponse().getStatus()).as("%s: %s", url, contentOf(result)).isEqualTo(200);
		int bytes = result.getResponse().getContentAsByteArray().length;
		return "%6d ms  %s%s".formatted(ms, url, xlsx ? "  (" + bytes / 1024 + " KB)" : "");
	}

	private String explain(String title, String sql) {
		List<String> plan = db.sql("EXPLAIN (ANALYZE, COSTS OFF) " + sql).query(String.class).list();
		return "--- " + title + "\n" + String.join("\n", plan);
	}

}
