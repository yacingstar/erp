package dz.erp.backend.platform.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.IntegrationTestBase;
import dz.erp.backend.platform.access.SystemRole;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Onboarded;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * audit_log.company_id (V23, prompt 25 item 0a). A tenant with companies A and B:
 * <ul>
 *   <li>a change in A is written with company A, in B with company B (platform.AuditTrail), an access with ITS company,
 *       a user / role change with no company (tenant level);</li>
 *   <li>the owner sees every row; a Gérant of A only sees A's rows (not B's, not the tenant-level ones); a Gérant of A AND
 *       B (platform.audit.view in every company) also sees the tenant-level rows; the filter options follow.</li>
 * </ul>
 */
class AuditCompanyScopeIntegrationTests extends IntegrationTestBase {

	@Value("${spring.datasource.password}")
	private String appPassword;

	@Test
	void eachRowHasItsCompanyAndOnlyTheAuditorsOfThatCompanySeeIt() {
		Onboarded t = onboard("Audit sociétés");
		long companyA = t.companyId();
		long companyB = db.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Audit Société B') RETURNING id")
			.param(t.tenantId()).query(Long.class).single();
		db.sql("INSERT INTO depot (tenant_id, company_id, code, name) VALUES (?, ?, 'PRIN', 'Dépôt B')")
			.params(t.tenantId(), companyB).update();
		Api owner = owner(t);                                         // two companies: no automatic choice
		assertThat(owner.post("/api/auth/select-company", Map.of("companyId", companyA)).status()).isEqualTo(200);

		// ---------- company A: settings; tenant level: a new user; company B: an access, then settings ----------
		assertThat(owner.putCurrent("/api/settings/company", body("legalName", "Audit Société A", "taxRegime", "NORMAL"))
			.status()).isEqualTo(200);
		Res created = owner.post("/api/settings/users", body("fullName", "Nouvel employé", "phone", nextPhone(),
				"email", null, "language", "fr", "owner", false));
		assertThat(created.status()).as("%s", created.body()).isEqualTo(201);
		long newUser = created.at("/user/id").asLong();
		long cashierRole = db.sql("SELECT id FROM role WHERE tenant_id = ? AND system_code = 'CASHIER'")
			.param(t.tenantId()).query(Long.class).single();
		assertThat(owner.post("/api/settings/users/" + newUser + "/accesses",
				body("companyId", companyB, "depotId", null, "roleId", cashierRole)).status()).isEqualTo(201);
		assertThat(owner.post("/api/auth/select-company", Map.of("companyId", companyB)).status()).isEqualTo(200);
		assertThat(owner.putCurrent("/api/settings/company", body("legalName", "Audit Société B2", "taxRegime", "NORMAL"))
			.status()).isEqualTo(200);

		// ---------- what was written ----------
		assertThat(companyOf(t, "COMPANY_SETTINGS", companyA)).isEqualTo(companyA);
		assertThat(companyOf(t, "COMPANY_SETTINGS", companyB)).isEqualTo(companyB);
		assertThat(companyOf(t, "USER_CREATE", newUser)).as("a user is tenant-level").isNull();
		assertThat(db.sql("SELECT company_id FROM audit_log WHERE tenant_id = ? AND action = 'ACCESS_ADD'")
			.param(t.tenantId()).query(Long.class).single()).as("an access belongs to its company").isEqualTo(companyB);

		// ---------- who sees what ----------
		assertThat(actions(owner)).containsExactlyInAnyOrder("COMPANY_SETTINGS", "COMPANY_SETTINGS", "USER_CREATE",
				"ACCESS_ADD");

		Api managerOfA = login(createUser(t, companyA, SystemRole.MANAGER), PASSWORD);
		JsonNode rowsOfA = managerOfA.get("/api/settings/audit").at("/items");
		assertThat(rowsOfA.size()).isEqualTo(1);
		assertThat(rowsOfA.get(0).at("/action").asString()).isEqualTo("COMPANY_SETTINGS");
		assertThat(rowsOfA.get(0).at("/companyId").asLong()).isEqualTo(companyA);
		assertThat(rowsOfA.get(0).at("/companyName").asString()).isEqualTo("Audit Société A");
		JsonNode optionsOfA = managerOfA.get("/api/settings/audit/options").body();
		assertThat(optionsOfA.at("/actions").toString()).isEqualTo("[\"COMPANY_SETTINGS\"]");
		assertThat(optionsOfA.at("/entityTypes").toString()).isEqualTo("[\"company\"]");
		// filtering by B's row id does not reveal it
		assertThat(managerOfA.get("/api/settings/audit?entityType=company&entityId=" + companyB).at("/items").size())
			.isZero();

		String bothPhone = createUser(t, companyA, SystemRole.MANAGER);
		long bothId = db.sql("SELECT id FROM app_user WHERE phone = ?").param(bothPhone).query(Long.class).single();
		long managerRole = db.sql("SELECT id FROM role WHERE tenant_id = ? AND system_code = 'MANAGER'")
			.param(t.tenantId()).query(Long.class).single();
		db.sql("INSERT INTO user_access (tenant_id, user_id, company_id, role_id) VALUES (?, ?, ?, ?)")
			.params(t.tenantId(), bothId, companyB, managerRole).update();
		Api managerOfBoth = login(bothPhone, PASSWORD);
		assertThat(managerOfBoth.post("/api/auth/select-company", Map.of("companyId", companyA)).status()).isEqualTo(200);
		assertThat(actions(managerOfBoth)).as("audit.view in every company: also the tenant-level rows")
			.containsExactlyInAnyOrder("COMPANY_SETTINGS", "COMPANY_SETTINGS", "USER_CREATE", "ACCESS_ADD");

		// a third company where nobody but the owner has a role: the "both" manager no longer audits EVERY company
		db.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Audit Société C')").param(t.tenantId()).update();
		assertThat(actions(managerOfBoth)).as("not in every company any more: no tenant-level rows")
			.containsExactlyInAnyOrder("COMPANY_SETTINGS", "COMPANY_SETTINGS", "ACCESS_ADD");
		assertThat(actions(owner)).contains("USER_CREATE");
	}

	/** V23 on a database that already holds audit rows (as in production): the old rows get their company. */
	@Test
	void v23BackFillsTheCompanyOfTheExistingRows() {
		String database = "v23_check";
		db.sql("DROP DATABASE IF EXISTS " + database).update();
		db.sql("CREATE DATABASE " + database).update();
		try {
			String url = postgres.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + database + "$1");
			flyway(url).target("22").load().migrate();
			JdbcClient old = JdbcClient.create(new DriverManagerDataSource(url, postgres.getUsername(),
					postgres.getPassword()));
			long tenant = old.sql("INSERT INTO tenant (name, subscription_ends_on) VALUES ('Ancien', '2030-01-01') RETURNING id")
				.query(Long.class).single();
			long company = old.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Ancien SARL') RETURNING id")
				.param(tenant).query(Long.class).single();
			long other = old.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Autre SARL') RETURNING id")
				.param(tenant).query(Long.class).single();
			long level = old.sql("INSERT INTO price_level (tenant_id, company_id, name, is_default) VALUES (?, ?, 'Gros', TRUE) RETURNING id")
				.params(tenant, company).query(Long.class).single();
			long customer = old.sql("INSERT INTO customer (tenant_id, company_id, code, name, price_level_id) VALUES (?, ?, 'C', 'Client', ?) RETURNING id")
				.params(tenant, company, level).query(Long.class).single();
			List<Object[]> rows = new ArrayList<>();
			rows.add(new Object[] { "customer", customer, "CUSTOMER_CREDIT_TERMS", null, "{\"creditLimit\": 5}" });
			rows.add(new Object[] { "company", company, "COMPANY_SETTINGS", null, "{\"legalName\": \"x\"}" });
			rows.add(new Object[] { "import", other, "IMPORT_CUSTOMERS", null, "{\"created\": 2}" });
			rows.add(new Object[] { "user_access", 77L, "ACCESS_REMOVE", "{\"companyId\": " + other + "}", null });
			rows.add(new Object[] { "user_access", 78L, "ACCESS_UPDATE", "{\"companyId\": " + company + "}",
					"{\"companyId\": " + other + "}" });
			rows.add(new Object[] { "app_user", 5L, "USER_CREATE", null, "{\"fullName\": \"U\"}" });
			rows.add(new Object[] { "tenant", tenant, "TENANT_UPDATE", "{\"status\": \"ACTIVE\"}", "{\"status\": \"SUSPENDED\"}" });
			for (Object[] row : rows) {
				old.sql("""
						INSERT INTO audit_log (tenant_id, entity_type, entity_id, action, old_values, new_values)
						VALUES (?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb))""")
					.params(tenant, row[0], row[1], row[2], row[3], row[4]).update();
			}

			flyway(url).load().migrate();

			Map<String, Object> byAction = new java.util.HashMap<>();
			old.sql("SELECT action, company_id FROM audit_log WHERE tenant_id = ?").param(tenant)
				.query((rs, i) -> byAction.put(rs.getString("action"), rs.getObject("company_id", Long.class))).list();
			assertThat(byAction).containsEntry("CUSTOMER_CREDIT_TERMS", company)
				.containsEntry("COMPANY_SETTINGS", company)
				.containsEntry("IMPORT_CUSTOMERS", other)
				.containsEntry("ACCESS_REMOVE", other)
				.containsEntry("ACCESS_UPDATE", null)                     // moved between two companies: tenant level
				.containsEntry("USER_CREATE", null)
				.containsEntry("TENANT_UPDATE", null);
			// still insert-only, FORCE RLS back on audit_log and the touched tables
			assertThat(old.sql("SELECT tgenabled FROM pg_trigger WHERE tgname = 'audit_log_insert_only'")
				.query(String.class).single()).isEqualTo("O");
			assertThat(old.sql("""
					SELECT COUNT(*) FROM pg_class WHERE relname IN ('audit_log', 'company', 'customer', 'product', 'payment')
					   AND NOT relforcerowsecurity""").query(Long.class).single()).isZero();
			// a company of ANOTHER tenant is refused by the composite foreign key
			long otherTenant = old.sql("INSERT INTO tenant (name, subscription_ends_on) VALUES ('Autre', '2030-01-01') RETURNING id")
				.query(Long.class).single();
			org.assertj.core.api.Assertions.assertThatThrownBy(() -> old.sql("""
					INSERT INTO audit_log (tenant_id, company_id, entity_type, entity_id, action)
					VALUES (?, ?, 'x', 1, 'X')""").params(otherTenant, company).update())
				.hasMessageContaining("audit_log_tenant_company_fk");
		}
		finally {
			db.sql("DROP DATABASE IF EXISTS " + database + " WITH (FORCE)").update();
		}
	}

	private org.flywaydb.core.api.configuration.FluentConfiguration flyway(String url) {
		return Flyway.configure()
			.dataSource(url, postgres.getUsername(), postgres.getPassword())
			.locations("classpath:db/migration")
			.placeholders(Map.of("erp_app_password", appPassword));
	}

	private Long companyOf(Onboarded t, String action, long entityId) {
		List<Map<String, Object>> rows = db.sql(
				"SELECT company_id FROM audit_log WHERE tenant_id = ? AND action = ? AND entity_id = ?")
			.params(t.tenantId(), action, entityId).query().listOfRows();
		assertThat(rows).hasSize(1);
		Object company = rows.getFirst().get("company_id");          // null = tenant-level row
		return company == null ? null : ((Number) company).longValue();
	}

	private static List<String> actions(Api api) {
		List<String> actions = new ArrayList<>();
		api.get("/api/settings/audit?size=200").at("/items").forEach(row -> actions.add(row.at("/action").asString()));
		return actions;
	}

}
