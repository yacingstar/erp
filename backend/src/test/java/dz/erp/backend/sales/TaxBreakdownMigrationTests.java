package dz.erp.backend.sales;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;

import dz.erp.backend.IntegrationTestBase;
import dz.erp.backend.shared.totals.DocumentTotals;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * V21 (stored TVA breakdown) and V22 (settings.view grant, user_access audit columns, versions) on a database that
 * already holds validated documents, as in production: a throw-away database of the test container is migrated up to
 * V20, filled by SQL with 300 random validated sales documents (1 to 6 lines over 19 / 9 / 0 %, line discounts, global
 * discounts with awkward cents, some TVA-exempt / IFU) and 100 purchase documents, their totals computed by the SAME
 * Java calculator the application uses ({@link DocumentTotals}), then migrated to the end.
 * <p>
 * Checked for EVERY document: one back-filled row per rate, equal to {@code DocumentTotals.compute(...).taxes()}, and
 * Σ base = total HT, Σ TVA = total TVA (the totals never change). Drafts get no row.
 */
class TaxBreakdownMigrationTests extends IntegrationTestBase {

	@Value("${spring.datasource.password}")
	private String appPassword;

	private static final BigDecimal[] RATES = { new BigDecimal("19.00"), new BigDecimal("9.00"), new BigDecimal("0.00") };

	@Test
	void v21BackFillsTheBreakdownWithTheCalculatorsRuleAndV22GrantsSettingsView() {
		String database = "v21_check";
		db.sql("DROP DATABASE IF EXISTS " + database).update();
		db.sql("CREATE DATABASE " + database).update();
		try {
			String url = postgres.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + database + "$1");
			flyway(url).target("20").load().migrate();
			JdbcClient old = JdbcClient.create(new DriverManagerDataSource(url, postgres.getUsername(),
					postgres.getPassword()));

			// ---------- a tenant as it was before V21 ----------
			long tenant = old.sql("INSERT INTO tenant (name, subscription_ends_on) VALUES ('Ancien', '2030-01-01') RETURNING id")
				.query(Long.class).single();
			long company = old.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Ancien SARL') RETURNING id")
				.param(tenant).query(Long.class).single();
			long depot = old.sql("INSERT INTO depot (tenant_id, company_id, code, name) VALUES (?, ?, 'PRIN', 'P') RETURNING id")
				.params(tenant, company).query(Long.class).single();
			long unit = old.sql("INSERT INTO unit (tenant_id, company_id, code, name_fr) VALUES (?, ?, 'PCS', 'Pièce') RETURNING id")
				.params(tenant, company).query(Long.class).single();
			Map<BigDecimal, Long> taxRates = new HashMap<>();
			for (BigDecimal rate : RATES) {
				taxRates.put(rate, old.sql("""
						INSERT INTO tax_rate (tenant_id, company_id, code, name, rate) VALUES (?, ?, ?, ?, ?) RETURNING id""")
					.params(tenant, company, "T" + rate.intValue(), "TVA " + rate, rate).query(Long.class).single());
			}
			long level = old.sql("INSERT INTO price_level (tenant_id, company_id, name, is_default) VALUES (?, ?, 'Gros', TRUE) RETURNING id")
				.params(tenant, company).query(Long.class).single();
			long customer = old.sql("INSERT INTO customer (tenant_id, company_id, code, name, price_level_id) VALUES (?, ?, 'C', 'Client', ?) RETURNING id")
				.params(tenant, company, level).query(Long.class).single();
			long supplier = old.sql("INSERT INTO supplier (tenant_id, company_id, code, name) VALUES (?, ?, 'F', 'Fournisseur') RETURNING id")
				.params(tenant, company).query(Long.class).single();
			long product = old.sql("""
					INSERT INTO product (tenant_id, company_id, code, name_fr, base_unit_id, tax_rate_id)
					VALUES (?, ?, 'P', 'Produit', ?, ?) RETURNING id""")
				.params(tenant, company, unit, taxRates.get(RATES[0])).query(Long.class).single();
			Map<String, Long> roles = new HashMap<>();
			for (String code : List.of("OWNER", "MANAGER", "CASHIER")) {
				roles.put(code, old.sql("INSERT INTO role (tenant_id, name, is_system, system_code) VALUES (?, ?, TRUE, ?) RETURNING id")
					.params(tenant, code, code).query(Long.class).single());
			}
			long user = old.sql("INSERT INTO app_user (tenant_id, full_name, phone, password_hash) VALUES (?, 'U', ?, 'x') RETURNING id")
				.params(tenant, "+213" + nextPhone().substring(1)).query(Long.class).single();
			old.sql("INSERT INTO user_access (tenant_id, user_id, company_id, role_id) VALUES (?, ?, ?, ?)")
				.params(tenant, user, company, roles.get("CASHIER")).update();

			// ---------- documents, totals from the calculator ----------
			Random random = new Random(24);
			Map<Long, DocumentTotals.Result> expectedSales = new HashMap<>();
			for (int n = 1; n <= 300; n++) {
				boolean exempt = n % 10 == 0;
				boolean ifuCustomer = n % 13 == 0;
				boolean ifuCompany = n % 17 == 0;
				List<DocumentTotals.Line> lines = randomLines(random);
				BigDecimal global = n % 3 == 0 ? BigDecimal.ZERO : new BigDecimal(random.nextInt(1500)).movePointLeft(2);
				DocumentTotals.Result r = DocumentTotals.compute(new DocumentTotals.Input(lines, global, exempt,
						ifuCustomer, ifuCompany, DocumentTotals.StampDuty.none()));
				long doc = old.sql("""
						INSERT INTO sales_document (tenant_id, company_id, doc_type, status, number, depot_id, customer_id,
						       price_level_id, customer_name, customer_tax_regime, customer_tva_exempt, company_tax_regime,
						       global_discount_pct, subtotal_ht, global_discount_amount, total_ht, total_tva, total_ttc,
						       validated_at, payment_method)
						VALUES (?, ?, 'INVOICE', 'VALIDATED', ?, ?, ?, ?, 'Client', ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), 'TERM')
						RETURNING id""")
					.params(tenant, company, "FA-" + n, depot, customer, level, ifuCustomer ? "IFU" : "NORMAL", exempt,
							ifuCompany ? "IFU" : "NORMAL", global, r.subtotalHt(), r.globalDiscountAmount(), r.totalHt(),
							r.totalTva(), r.totalHt().add(r.totalTva()))
					.query(Long.class).single();
				insertLines(old, "sales_document_line", tenant, company, doc, product, taxRates, lines, r);
				expectedSales.put(doc, r);
			}
			Map<Long, DocumentTotals.Result> expectedPurchases = new HashMap<>();
			for (int n = 1; n <= 100; n++) {
				List<DocumentTotals.Line> lines = randomLines(random);
				BigDecimal global = new BigDecimal(random.nextInt(900)).movePointLeft(2);
				DocumentTotals.Result r = DocumentTotals.compute(DocumentTotals.Input.of(lines, global));
				long doc = old.sql("""
						INSERT INTO purchase_document (tenant_id, company_id, doc_type, status, number, depot_id,
						       supplier_id, supplier_name, company_tax_regime, supplier_invoice_number,
						       global_discount_pct, subtotal_ht, global_discount_amount, total_ht, total_tva, total_ttc,
						       validated_at)
						VALUES (?, ?, 'INVOICE', 'VALIDATED', ?, ?, ?, 'F', 'NORMAL', ?, ?, ?, ?, ?, ?, ?, now())
						RETURNING id""")
					.params(tenant, company, "FF-" + n, depot, supplier, "BILL-" + n, global, r.subtotalHt(),
							r.globalDiscountAmount(), r.totalHt(), r.totalTva(), r.totalHt().add(r.totalTva()))
					.query(Long.class).single();
				insertLines(old, "purchase_document_line", tenant, company, doc, product, taxRates, lines, r);
				expectedPurchases.put(doc, r);
			}
			// a draft: no stored breakdown
			long draft = old.sql("""
					INSERT INTO sales_document (tenant_id, company_id, doc_type, depot_id, customer_id, price_level_id,
					       customer_name, customer_tax_regime, customer_tva_exempt)
					VALUES (?, ?, 'INVOICE', ?, ?, ?, 'Client', 'NORMAL', FALSE) RETURNING id""")
				.params(tenant, company, depot, customer, level).query(Long.class).single();

			flyway(url).load().migrate();

			// ---------- V21: every document, rate by rate, equals the calculator ----------
			checkRows(old, "sales_document_tax", expectedSales);
			checkRows(old, "purchase_document_tax", expectedPurchases);
			assertThat(old.sql("SELECT COUNT(*) FROM sales_document_tax WHERE document_id = ?").param(draft)
				.query(Long.class).single()).as("a draft has no stored breakdown").isZero();
			// the totals never change: Σ base = total HT, Σ TVA = total TVA for every document
			for (String kind : List.of("sales", "purchase")) {
				assertThat(old.sql("""
						SELECT COUNT(*) FROM %1$s_document d
						  LEFT JOIN (SELECT document_id, SUM(base_ht) AS base, SUM(tva) AS tva FROM %1$s_document_tax
						              GROUP BY document_id) t ON t.document_id = d.id
						 WHERE d.status <> 'DRAFT'
						   AND (t.base IS DISTINCT FROM d.total_ht OR t.tva IS DISTINCT FROM d.total_tva)"""
					.formatted(kind)).query(Long.class).single()).as(kind).isZero();
			}
			assertThat(old.sql("SELECT relforcerowsecurity FROM pg_class WHERE relname IN ('sales_document', "
					+ "'sales_document_line', 'sales_document_tax', 'purchase_document', 'purchase_document_line', "
					+ "'purchase_document_tax')").query(Boolean.class).list()).hasSize(6).containsOnly(true);

			// ---------- V22 ----------
			List<String> granted = old.sql("""
					SELECT r.system_code FROM role_permission rp JOIN role r ON r.id = rp.role_id
					 WHERE rp.permission = 'platform.settings.view' ORDER BY 1""").query(String.class).list();
			assertThat(granted).containsExactly("MANAGER", "OWNER");
			assertThat(old.sql("SELECT created_at IS NOT NULL AND updated_at IS NOT NULL FROM user_access WHERE user_id = ?")
				.param(user).query(Boolean.class).single()).isTrue();
			assertThat(old.sql("SELECT version FROM sales_document WHERE id = ?").param(draft).query(Long.class).single())
				.isZero();

			// erp_app may read and insert the breakdown, never change it
			JdbcClient app = JdbcClient.create(new DriverManagerDataSource(url, "erp_app", appPassword));
			assertThat(app.sql("""
					SELECT has_table_privilege('erp_app', 'sales_document_tax', 'UPDATE')
					    OR has_table_privilege('erp_app', 'sales_document_tax', 'DELETE')
					    OR has_table_privilege('erp_app', 'purchase_document_tax', 'UPDATE')""").query(Boolean.class)
				.single()).isFalse();
			assertThat(app.sql("SELECT COUNT(*) FROM sales_document_tax").query(Long.class).single())
				.as("RLS: no tenant set, no row").isZero();
		}
		finally {
			db.sql("DROP DATABASE IF EXISTS " + database + " WITH (FORCE)").update();
		}
	}

	/** 1 to 6 lines, random quantities, prices (4 decimals) and line discounts over the three rates. */
	private static List<DocumentTotals.Line> randomLines(Random random) {
		int count = 1 + random.nextInt(6);
		List<DocumentTotals.Line> lines = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			BigDecimal qty = new BigDecimal(1 + random.nextInt(4000)).movePointLeft(random.nextInt(3));
			BigDecimal price = new BigDecimal(1 + random.nextInt(9_999_999)).movePointLeft(4);
			BigDecimal discount = random.nextInt(3) == 0 ? new BigDecimal(random.nextInt(2500)).movePointLeft(2)
					: BigDecimal.ZERO;
			lines.add(new DocumentTotals.Line(qty, price, discount, RATES[random.nextInt(RATES.length)]));
		}
		return lines;
	}

	private static void insertLines(JdbcClient db, String table, long tenant, long company, long doc, long product,
			Map<BigDecimal, Long> taxRates, List<DocumentTotals.Line> lines, DocumentTotals.Result r) {
		for (int i = 0; i < lines.size(); i++) {
			DocumentTotals.Line l = lines.get(i);
			db.sql("""
					INSERT INTO %s (tenant_id, company_id, document_id, line_no, product_id, description, quantity,
					       qty_base, unit_price_ht, discount_pct, tax_rate_id, tax_rate_pct, line_total_ht)
					VALUES (?, ?, ?, ?, ?, 'Produit', ?, ?, ?, ?, ?, ?, ?)""".formatted(table))
				.params(tenant, company, doc, i + 1, product, l.quantity(), l.quantity(), l.unitPriceHt(),
						l.discountPct(), taxRates.get(l.taxRatePct()), l.taxRatePct(), r.lineTotalsHt().get(i))
				.update();
		}
	}

	private static void checkRows(JdbcClient db, String table, Map<Long, DocumentTotals.Result> expected) {
		Map<Long, List<DocumentTotals.TaxLine>> stored = new HashMap<>();
		db.sql("SELECT document_id, tax_rate_pct, base_ht, tva FROM " + table + " ORDER BY document_id, tax_rate_pct")
			.query(rs -> {
				stored.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new DocumentTotals.TaxLine(
						rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4)));
			});
		int compared = 0;
		for (Map.Entry<Long, DocumentTotals.Result> e : expected.entrySet()) {
			List<DocumentTotals.TaxLine> rows = stored.getOrDefault(e.getKey(), List.of());
			List<DocumentTotals.TaxLine> want = e.getValue().taxes();
			assertThat(rows).as("%s document %s", table, e.getKey()).hasSameSizeAs(want);
			for (int i = 0; i < want.size(); i++) {
				assertThat(rows.get(i).ratePct()).isEqualByComparingTo(want.get(i).ratePct());
				assertThat(rows.get(i).baseHt()).as("%s doc %s base %s", table, e.getKey(), want.get(i).ratePct())
					.isEqualByComparingTo(want.get(i).baseHt().setScale(2, RoundingMode.UNNECESSARY));
				assertThat(rows.get(i).tva()).as("%s doc %s tva %s", table, e.getKey(), want.get(i).ratePct())
					.isEqualByComparingTo(want.get(i).tva());
				compared++;
			}
		}
		assertThat(compared).isGreaterThan(expected.size());
	}

	private FluentConfiguration flyway(String url) {
		return Flyway.configure()
			.dataSource(url, postgres.getUsername(), postgres.getPassword())
			.locations("classpath:db/migration")
			.placeholders(Map.of("erp_app_password", appPassword));
	}

}
