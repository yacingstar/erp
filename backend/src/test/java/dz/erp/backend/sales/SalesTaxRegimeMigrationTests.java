package dz.erp.backend.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;

import dz.erp.backend.IntegrationTestBase;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * V14 on a database that already has sales documents: a throw-away database migrated to V13, filled with a NORMAL
 * and an IFU company, each with a validated, a cancelled and a draft document, then migrated to the end. The
 * validated / cancelled documents get their company's regime; drafts stay NULL; the new company columns get their
 * defaults; FORCE RLS is back on.
 */
class SalesTaxRegimeMigrationTests extends IntegrationTestBase {

	@Value("${spring.datasource.password}")
	private String appPassword;

	@Test
	void v14BackfillsTheCompanyTaxRegimeOfValidatedDocuments() {
		String database = "v14_check";
		db.sql("DROP DATABASE IF EXISTS " + database).update();
		db.sql("CREATE DATABASE " + database).update();
		try {
			String url = postgres.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + database + "$1");
			flyway(url).target("13").load().migrate();
			JdbcClient old = JdbcClient.create(new DriverManagerDataSource(url, postgres.getUsername(),
					postgres.getPassword()));
			long normal = company(old, "Normale", "NORMAL");
			long ifu = company(old, "Forfait", "IFU");

			flyway(url).load().migrate();

			assertThat(regimes(old, normal)).isEqualTo(Map.of("VALIDATED", "NORMAL", "CANCELLED", "NORMAL", "DRAFT", "-"));
			assertThat(regimes(old, ifu)).isEqualTo(Map.of("VALIDATED", "IFU", "CANCELLED", "IFU", "DRAFT", "-"));
			assertThat(old.sql("SELECT document_language FROM company WHERE id = ?").param(normal).query(String.class)
				.single()).isEqualTo("FR");
			assertThat(old.sql("SELECT COUNT(*) FROM company WHERE logo IS NULL AND logo_content_type IS NULL")
				.query(Long.class).single()).isEqualTo(2);
			assertThat(old.sql("SELECT relforcerowsecurity FROM pg_class WHERE relname IN ('company', 'sales_document')")
				.query(Boolean.class).list()).containsOnly(true);
			// from now on a validated document without the snapshot is refused by the database
			assertThatThrownBy(() -> old.sql("UPDATE sales_document SET company_tax_regime = NULL WHERE status = 'VALIDATED'")
				.update()).hasMessageContaining("sales_document_company_tax_regime_required_ck");
			assertThatThrownBy(() -> old.sql("UPDATE company SET document_language = 'EN'").update())
				.hasMessageContaining("company_document_language_ck");
		}
		finally {
			db.sql("DROP DATABASE IF EXISTS " + database + " WITH (FORCE)").update();
		}
	}

	private FluentConfiguration flyway(String url) {
		return Flyway.configure()
			.dataSource(url, postgres.getUsername(), postgres.getPassword())
			.locations("classpath:db/migration")
			.placeholders(Map.of("erp_app_password", appPassword));
	}

	/** A tenant + company (regime given) + depot + price level + customer + 3 invoices / proformas, as V13 had them. */
	private static long company(JdbcClient jdbc, String name, String regime) {
		long tenant = jdbc.sql("INSERT INTO tenant (name, subscription_ends_on) VALUES (?, DATE '2030-12-31') RETURNING id")
			.param(name).query(Long.class).single();
		long company = jdbc.sql("INSERT INTO company (tenant_id, legal_name, tax_regime) VALUES (?, ?, ?) RETURNING id")
			.params(tenant, name + " SARL", regime).query(Long.class).single();
		long depot = jdbc.sql("INSERT INTO depot (tenant_id, company_id, code, name) VALUES (?, ?, 'PRIN', 'Principal') RETURNING id")
			.params(tenant, company).query(Long.class).single();
		long level = jdbc.sql("INSERT INTO price_level (tenant_id, company_id, name, is_default) VALUES (?, ?, 'Gros', TRUE) RETURNING id")
			.params(tenant, company).query(Long.class).single();
		long customer = jdbc.sql("INSERT INTO customer (tenant_id, company_id, code, name, price_level_id) VALUES (?, ?, 'C', 'Client', ?) RETURNING id")
			.params(tenant, company, level).query(Long.class).single();
		String insert = """
				INSERT INTO sales_document (tenant_id, company_id, doc_type, status, number, depot_id, customer_id,
				       price_level_id, customer_name, customer_tax_regime, customer_tva_exempt, validated_at, cancelled_at,
				       cancel_reason)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'Client', 'NORMAL', FALSE, ?, ?, ?)""";
		jdbc.sql(insert).params(tenant, company, "INVOICE", "VALIDATED", "FA-1", depot, customer, level,
				java.sql.Timestamp.valueOf("2026-01-10 10:00:00"), null, null).update();
		jdbc.sql(insert).params(tenant, company, "PROFORMA", "CANCELLED", "PF-1", depot, customer, level,
				java.sql.Timestamp.valueOf("2026-01-10 10:00:00"), java.sql.Timestamp.valueOf("2026-01-11 10:00:00"),
				"erreur").update();
		jdbc.sql(insert).params(tenant, company, "DELIVERY", "DRAFT", null, depot, customer, level, null, null, null)
			.update();
		return company;
	}

	/** status → company_tax_regime ("-" for NULL) of the company's documents. */
	private static Map<String, String> regimes(JdbcClient jdbc, long company) {
		Map<String, String> result = new java.util.HashMap<>();
		jdbc.sql("SELECT status, COALESCE(company_tax_regime, '-') AS regime FROM sales_document WHERE company_id = ?")
			.param(company)
			.query(rs -> {
				result.put(rs.getString("status"), rs.getString("regime"));
			});
		return result;
	}

}
